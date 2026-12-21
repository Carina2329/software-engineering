package com.campus.contest.module.recommendation.service;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestDO;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.recommendation.dto.ContestBehaviorEvent;
import com.campus.contest.module.recommendation.dto.ContestDetailViewedRequest;
import com.campus.contest.module.recommendation.support.RecommendationRedisStore;
import com.campus.contest.module.recommendation.support.RecommendationRedisStore.IngestState;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

/**
 * 竞赛详情浏览行为的业务编排服务。
 *
 * <p>一次成功上报依次完成：从登录态获取用户、校验请求、确认竞赛对用户可见、
 * 在 Redis 中抢占事件上报状态、同步投递 Kafka、记录最近浏览系列，最后把事件
 * 标记为 sent。这样做的目的，是让网络重试尽量幂等，同时把“受理成功”和
 * “Flink 已经算出偏好”明确区分开。</p>
 *
 * <p>本流程采用 best-effort 语义。极端情况下仍可能产生少量重复或丢失：
 * 例如 Kafka 已接收但 sent 标记失败时，客户端重试会让同一事件再次进入 Kafka；
 * 该重复由 Flink 消费侧按 {@code event_id} 再做一次兜底去重。</p>
 */
@Service
@RequiredArgsConstructor
public class BehaviorEventService {

    /** 第一版唯一支持的浏览行为类型。 */
    public static final String EVENT_TYPE = "contest_detail_viewed";

    /** 只接受 URL 安全的短 ID，避免 Redis 键和日志被任意字符污染。 */
    private static final Pattern EVENT_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    /** 第一版竞赛 ID 为数据库生成的十进制主键。 */
    private static final Pattern CONTEST_ID_PATTERN = Pattern.compile("^[0-9]{1,32}$");

    private final CurrentUserProvider currentUserProvider;
    private final ContestAuthorizationService contestAuthorizationService;
    private final ContestAccessMapper contestAccessMapper;
    private final RecommendationRedisStore redisStore;
    private final BehaviorEventPublisher publisher;
    private final Clock clock;

    /**
     * 记录一次竞赛详情浏览。
     *
     * <p>先执行 {@link RecommendationRedisStore#beginIngest(String)}，是为了在
     * 正常重试场景下识别已经投递成功的事件。若状态为 pending，说明之前可能
     * 在 Kafka 确认前失败，允许再次发送；若为 sent，则不再重复投递。</p>
     *
     * <p>返回前会等待 Kafka broker ACK。Kafka 不可用时异常会向上抛出为
     * EP-100 的依赖不可用错误，Redis 状态保持 pending，供客户端使用同一个
     * {@code event_id} 重试。</p>
     */
    public void recordContestDetailViewed(ContestDetailViewedRequest request) {
        Long userId = currentUserProvider.requireUserId();
        String eventId = requireEventId(request.getEventId());
        Long contestId = requireContestId(request.getContestId());

        // 分类和可见性必须从服务端数据库读取，不能信任前端提交的扩展字段。
        ContestDO contest = requireVisibleContest(contestId);
        if (redisStore.beginIngest(eventId) == IngestState.SENT) {
            // 重试到达时仍刷新最近浏览系列，兼容“sent 已写但上次后续步骤中断”的场景。
            rememberLastContest(userId, contest);
            return;
        }

        /*
         * occurred_at 使用服务端时间并以 ISO-8601 字符串写入 Kafka。client_ts 只
         * 保留为诊断参考，避免客户端时钟错误把事件放进错误的 Flink 时间窗口。
         *
         * 消息 key 使用 user_id，使同一用户的浏览事件稳定进入同一 Kafka 分区；
         * 这有助于保持该用户事件进入 Flink 时的相对顺序。
         */
        publisher.publish(userId, new ContestBehaviorEvent(
                eventId,
                EVENT_TYPE,
                String.valueOf(userId),
                String.valueOf(contestId),
                contest.getCategory(),
                trimToNull(request.getClientTs()),
                OffsetDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS).toString()
        ));

        // 先记录最近浏览系列再标记 sent，避免 sent 短路后永远补不上 last_contest。
        rememberLastContest(userId, contest);
        redisStore.markSent(eventId);
    }

    /**
     * 查询当前用户有权看到的竞赛主档。
     *
     * <p>draft、不可见或无权访问的竞赛与不存在的竞赛统一返回 404，避免泄露
     * 其他组织尚未发布的数据是否存在。</p>
     */
    private ContestDO requireVisibleContest(Long contestId) {
        ContestAccessCriteria criteria = contestAuthorizationService.currentAccessCriteria();
        criteria.setContestId(contestId);
        ContestDO contest = contestAccessMapper.selectContestById(criteria);
        if (contest == null) {
            throw new BizException(
                    ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                    "竞赛不存在或对当前用户不可见"
            );
        }
        return contest;
    }

    /**
     * 记录学生最近浏览的竞赛系列，供 EP-101 排除刚浏览过的系列。
     *
     * <p>未分类竞赛不会进入 Flink 偏好统计，因此也没有必要更新这个键。键只
     * 保存竞赛系列 ID，不保存分类；分类仍以数据库主档为唯一事实来源。</p>
     */
    private void rememberLastContest(Long userId, ContestDO contest) {
        if (contest.getCategory() == null || contest.getCategory().isBlank()) {
            return;
        }
        redisStore.markLastContest(userId, contest.getId());
    }

    /** 校验事件 ID 格式；格式合法并不表示业务上一定允许重复投递。 */
    private String requireEventId(String value) {
        String normalized = trimToNull(value);
        if (normalized == null || !EVENT_ID_PATTERN.matcher(normalized).matches()) {
            throw new BizException(
                    ErrorCode.INVALID_PARAM.getCode(),
                    "event_id 必须为 1-64 位字母、数字、下划线或短横线"
            );
        }
        return normalized;
    }

    /** 将字符串竞赛 ID 转换为数据库主键，并拒绝非数字输入。 */
    private Long requireContestId(String value) {
        String normalized = trimToNull(value);
        if (normalized == null || !CONTEST_ID_PATTERN.matcher(normalized).matches()) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "contest_id 必须为数字字符串");
        }
        return Long.valueOf(normalized);
    }

    /** 空字符串统一归一化为 null，便于后续校验和可选字段处理。 */
    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
