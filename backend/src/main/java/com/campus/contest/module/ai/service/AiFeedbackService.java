package com.campus.contest.module.ai.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.ai.dto.AiFeedbackRequest;
import com.campus.contest.module.ai.entity.AiFeedbackDO;
import com.campus.contest.module.ai.entity.AiMessageDO;
import com.campus.contest.module.ai.mapper.AiFeedbackMapper;
import com.campus.contest.module.ai.mapper.AiMessageMapper;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 回答反馈。只能反馈自己的 assistant 消息；原因限 200 字并在落库前脱敏。
 *
 * <p>反馈按“消息 + 用户”唯一维度做幂等：同一用户对同一条助手消息重复提交时更新
 * 已有记录而不是新增；并发首次提交撞唯一键时回退为更新，保证接口契约稳定。
 * 归属校验失败统一返回资源不存在，不区分“消息不存在”与“消息不属于当前用户”，
 * 避免通过反馈接口探测他人消息 ID。</p>
 */
@Service
@RequiredArgsConstructor
public class AiFeedbackService {

    /** 允许的反馈取值，入参先 trim 再转大写后与本集合比对。 */
    private static final Set<String> RATINGS = Set.of("UP", "DOWN");
    /** 反馈原因的最大长度，超长部分直接截断。 */
    private static final int MAX_REASON_LENGTH = 200;

    private final AiMessageMapper messageMapper;
    private final AiFeedbackMapper feedbackMapper;
    /** 提供当前登录用户 ID，反馈归属只信任认证上下文而不信任入参。 */
    private final CurrentUserProvider currentUserProvider;
    /** 注入统一时钟，用于填充创建/更新时间。 */
    private final Clock clock;

    /**
     * 提交或更新一条回答反馈。
     *
     * <p>步骤与约束：</p>
     * <ol>
     *   <li>校验 {@code messageId} 非空，规范化 rating 并限制为 UP/DOWN，否则参数错误；</li>
     *   <li>从认证上下文取当前用户，查询消息并校验“存在、属于当前用户、角色为 ASSISTANT”，
     *       任一不满足统一抛资源不存在；</li>
     *   <li>对原因做脱敏与截断，然后按 messageId + userId 查询已有反馈，存在则更新，
     *       不存在则插入；插入撞唯一键时改为更新并发写入的那条记录；</li>
     *   <li>返回包含反馈 ID、消息 ID 与最终 rating 的响应映射。</li>
     * </ol>
     *
     * <p>失败语义：参数非法抛 {@code INVALID_PARAM}；归属不符抛 {@code RESOURCE_NOT_FOUND}；
     * 并发冲突时若再次查询仍找不到记录，则原样抛出唯一键异常，不吞错。</p>
     */
    public Map<String, Object> submit(Long messageId, AiFeedbackRequest request) {
        // 校验消息 ID 是否为空，缺失时无法定位反馈目标。
        if (messageId == null) {
            // 抛出参数非法业务异常，提示调用方必须传 messageId。
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "messageId 不能为空");
        }
        // rating 允许前后空格与大小写差异，统一归一化为大写后再与白名单比对。
        String rating = request == null || request.rating() == null
                ? ""
                : request.rating().trim().toUpperCase();
        // 校验归一化后的 rating 是否在 UP/DOWN 白名单内。
        if (!RATINGS.contains(rating)) {
            // 非 UP/DOWN 一律按参数非法拒绝。
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "rating 只能是 UP 或 DOWN");
        }
        // 从认证上下文取当前登录用户 ID，不信任请求体传入的用户标识。
        Long userId = currentUserProvider.requireUserId();
        // 按消息 ID 查询原始消息，用于校验归属与角色。
        AiMessageDO message = messageMapper.selectById(messageId);
        // 归属校验：消息必须存在、属于当前用户且是助手消息，否则按资源不存在处理，避免泄露他人消息是否存在。
        if (message == null
                || !userId.equals(message.getUserId())
                || !"ASSISTANT".equals(message.getRole())) {
            // 任一条件不满足都统一返回资源不存在，不区分具体失败原因。
            throw new BizException(
                    ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                    ErrorCode.RESOURCE_NOT_FOUND.getMessage()
            );
        }
        // 对反馈原因做脱敏、控制字符清理与 200 字截断。
        String reason = sanitizeReason(request.reason());
        // 取统一时钟的当前时间，作为本次反馈的创建/更新时间。
        LocalDateTime now = LocalDateTime.now(clock);
        // 按“消息 + 用户”查找已有反馈，实现同一用户重复提交时的覆盖更新。
        AiFeedbackDO existing = feedbackMapper.selectOne(Wrappers.<AiFeedbackDO>lambdaQuery()
                .eq(AiFeedbackDO::getMessageId, messageId)
                .eq(AiFeedbackDO::getUserId, userId)
                .last("LIMIT 1"));
        // 已有记录则复用，否则新建实体准备插入。
        AiFeedbackDO feedback = existing == null ? new AiFeedbackDO() : existing;
        // 写入反馈关联的消息 ID。
        feedback.setMessageId(messageId);
        // 写入反馈所属用户 ID。
        feedback.setUserId(userId);
        // 写入规范化后的反馈取值。
        feedback.setRating(rating);
        // 写入脱敏后的反馈原因（可能为 null）。
        feedback.setReason(reason);
        // 统一刷新更新时间。
        feedback.setUpdatedAt(now);
        // 根据是否存在旧记录区分“首次插入”与“覆盖更新”。
        if (existing == null) {
            // 首次提交时补充创建时间。
            feedback.setCreatedAt(now);
            // 尝试插入新反馈，唯一键并发冲突时走 catch 兜底。
            try {
                // 写入一条新的反馈记录。
                feedbackMapper.insert(feedback);
            } catch (org.springframework.dao.DuplicateKeyException duplicate) {
                // 并发提交时唯一键冲突，改为更新已有反馈，保持“重复提交会更新”的契约。
                AiFeedbackDO concurrent = feedbackMapper.selectOne(Wrappers.<AiFeedbackDO>lambdaQuery()
                        .eq(AiFeedbackDO::getMessageId, messageId)
                        .eq(AiFeedbackDO::getUserId, userId)
                        .last("LIMIT 1"));
                // 若冲突后仍查不到记录，说明不是预期并发场景。
                if (concurrent == null) {
                    // 冲突后仍查不到记录，说明并非预期的并发写入，原样抛出异常交由上层处理。
                    throw duplicate;
                }
                // 复用并发写入那条记录的 ID，改为按主键更新。
                feedback.setId(concurrent.getId());
                // 保留并发写入记录的原始创建时间，不覆盖。
                feedback.setCreatedAt(concurrent.getCreatedAt());
                // 按主键更新这条并发已存在的反馈。
                feedbackMapper.updateById(feedback);
            }
        } else {
            // 已有反馈记录时直接按主键覆盖更新。
            feedbackMapper.updateById(feedback);
        }
        // 响应中 ID 统一转字符串，避免前端大整数精度丢失。
        Map<String, Object> result = new LinkedHashMap<>();
        // 反馈 ID 转字符串，空值保持 null。
        result.put("id", feedback.getId() == null ? null : String.valueOf(feedback.getId()));
        // 消息 ID 转字符串返回。
        result.put("message_id", String.valueOf(messageId));
        // 返回最终生效的 rating。
        result.put("rating", rating);
        // 返回组装好的反馈响应映射。
        return result;
    }

    /**
     * 对反馈原因做脱敏、控制字符清理与长度截断。
     *
     * <p>依次将邮箱、大陆手机号、6 位及以上连续数字替换为 {@code ***}，把控制字符
     * 替换为空格后 trim；超过 200 字截断到 200 字。空白或纯空内容归一化为 null，
     * 表示不保存原因。包级可见以便单元测试直接验证脱敏规则。</p>
     */
    String sanitizeReason(String raw) {
        // 空白或纯空内容视为没有原因，直接返回 null。
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        // 先做模式脱敏：邮箱 → 手机号 → 长数字串，顺序保证邮箱内的数字不会先被部分替换。
        String value = raw.trim()
                .replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "***")
                .replaceAll("1[3-9]\\d{9}", "***")
                .replaceAll("\\b\\d{6,}\\b", "***");
        // 控制字符统一替换为空格，避免破坏日志或前端渲染。
        value = value.replaceAll("[\\p{Cntrl}]", " ").trim();
        // 超过 200 字时直接截断到上限。
        if (value.length() > MAX_REASON_LENGTH) {
            // 截取前 200 个字符作为最终原因。
            value = value.substring(0, MAX_REASON_LENGTH);
        }
        // 截断后若只剩空白则归一化为 null，否则返回脱敏文本。
        return value.isBlank() ? null : value;
    }
}
