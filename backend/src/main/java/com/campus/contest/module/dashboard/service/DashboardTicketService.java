package com.campus.contest.module.dashboard.service;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.dashboard.dto.DashboardTicket;
import com.campus.contest.module.dashboard.vo.DashboardTicketVO;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * 数字大屏 WebSocket 一次性连接票据的签发与消费服务。
 *
 * <p>票据用于解决浏览器 WebSocket 握手无法携带 Authorization 请求头的问题：
 * 用户先通过已认证的 HTTP 接口申请一张短时票据，再以查询参数连接 WebSocket；
 * 服务端在连接建立时消费票据并恢复用户与会话身份。</p>
 *
 * <p>安全设计：票据使用 {@link SecureRandom} 生成 32 字节随机数并做无填充
 * Base64URL 编码；载荷只保存用户 ID 和登录会话 ID；Redis 中 30 秒过期；消费
 * 时通过 Lua 脚本把 GET 与 DEL 组合成原子操作，保证同一票据只能被成功消费一次。
 * Redis 不可用或写入失败统一转换为依赖不可用错误码，不降级为可绕过校验。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DashboardTicketService {

    /** Redis 中数字大屏票据键的统一前缀。 */
    private static final String TICKET_KEY_PREFIX = "dashboard:ws:ticket:";
    /** 票据有效期 30 秒，从签发到握手消费的时间窗口保持很短。 */
    private static final Duration TICKET_TTL = Duration.ofSeconds(30);
    /** 票据随机字节数，32 字节提供足够熵值，降低被猜测风险。 */
    private static final int TICKET_BYTES = 32;
    /**
     * 原子消费脚本：读取票据值后若存在立即删除，并返回原值。
     *
     * <p>使用 Lua 脚本而非先 GET 再 DEL，避免并发握手时同一票据被多次消费。</p>
     */
    private static final RedisScript<String> CONSUME_SCRIPT = new DefaultRedisScript<>(
            """
            local value = redis.call('GET', KEYS[1])
            if value then
                redis.call('DEL', KEYS[1])
            end
            return value
            """,
            String.class
    );

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final CurrentUserProvider currentUserProvider;
    private final DashboardAccessService accessService;
    private final Clock clock;
    /** 票据随机源，使用密码学安全随机数生成器。 */
    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * 为当前登录用户签发一张新的 WebSocket 票据。
     *
     * <p>先校验当前用户具备数字大屏访问权限，再以当前用户 ID 和当前登录会话 ID
     * 生成票据。票据与会话绑定，后续握手时还会校验该会话仍有效。</p>
     */
    public DashboardTicketVO createCurrentTicket() {
        // 签发前先校验当前用户具备数字大屏功能权限和 GLOBAL 数据范围。
        accessService.requireCurrentAccess();
        // 以当前用户 ID 和当前登录会话 ID 生成并返回一次性票据。
        return create(
                // 当前登录用户 ID，票据绑定该用户。
                currentUserProvider.requireUserId(),
                // 当前登录会话 ID，后续握手时还需校验该会话仍有效。
                currentUserProvider.requireSessionId()
        );
    }

    /**
     * 为指定用户与会话生成并保存票据。
     *
     * <p>步骤：生成 32 字节随机数并编码为票据字符串 → 计算过期时间 → 把身份载荷
     * 序列化后以 {@code SET NX} 写入 Redis 并设置 30 秒过期 → 返回票据及按业务
     * 时区表示的过期时间。写入未成功（键冲突）或 Redis/序列化异常时统一抛出依赖
     * 不可用错误。</p>
     */
    public DashboardTicketVO create(Long userId, String sessionId) {
        // 分配 32 字节随机缓冲区，作为票据的熵源。
        byte[] randomBytes = new byte[TICKET_BYTES];
        // 使用密码学安全随机数填充随机字节。
        secureRandom.nextBytes(randomBytes);
        // 做无填充 Base64URL 编码，得到可放入 URL 查询参数的票据字符串。
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        // 按当前时间加 30 秒有效期计算票据过期时刻。
        Instant expiresAt = clock.instant().plus(TICKET_TTL);
        // 序列化票据载荷并写入 Redis，失败统一转为依赖不可用异常。
        try {
            // 把用户 ID 和会话 ID 序列化为 JSON 载荷，避免票据本身携带敏感信息。
            String payload = objectMapper.writeValueAsString(new DashboardTicket(userId, sessionId));
            // 使用 setIfAbsent 确保不会覆盖已有票据键，理论上随机碰撞极低，失败按服务不可用处理。
            Boolean created = redisTemplate.opsForValue().setIfAbsent(
                    // Redis 键由统一前缀和票据字符串拼接而成。
                    ticketKey(ticket),
                    // 写入的值为序列化后的身份载荷。
                    payload,
                    // 设置 30 秒过期时间，票据仅在短时间窗口内可用。
                    TICKET_TTL
            );
            // SET NX 未成功说明键已存在（极小概率随机碰撞），按服务不可用处理。
            if (!Boolean.TRUE.equals(created)) {
                // 抛出依赖不可用业务异常，避免覆盖已有票据或降级处理。
                throw unavailable();
            }
            // 返回票据字符串和按业务时区表示、精确到秒的过期时间。
            return new DashboardTicketVO(
                    // 客户端需要放入 WebSocket 连接查询参数的票据字符串。
                    ticket,
                    // 过期时间转换为上海业务时区并截断到秒输出。
                    expiresAt.atZone(DashboardOverviewService.BUSINESS_ZONE)
                            // 转为带时区偏移量的时间对象。
                            .toOffsetDateTime()
                            // 截断到秒，去掉更细的时间精度。
                            .truncatedTo(ChronoUnit.SECONDS)
            );
        } catch (DataAccessException | JsonProcessingException exception) {
            // Redis 访问异常或载荷序列化异常都说明票据服务不可用。
            log.warn("数字大屏票据写入失败: {}", exception.getClass().getSimpleName());
            // 统一抛出依赖不可用业务异常。
            throw unavailable();
        }
    }

    /**
     * 消费一张票据并返回其中的身份载荷。
     *
     * <p>票据为空或空白时返回空；Redis 执行原子脚本读取并删除键，Redis 访问异常
     * 抛出依赖不可用错误；键不存在或值为空表示票据无效或已被消费，返回空；
     * 载荷无法解析或缺少用户 ID、会话 ID 时同样返回空。只有成功解析出完整身份
     * 的票据才会返回。</p>
     */
    public Optional<DashboardTicket> consume(String ticket) {
        // 票据为空或空白时无需访问 Redis，直接视为无效票据。
        if (ticket == null || ticket.isBlank()) {
            // 返回空结果，由调用方按无效票据关闭连接。
            return Optional.empty();
        }
        // 声明从 Redis 读取并删除票据后得到的原始载荷。
        String payload;
        // 通过 Lua 脚本原子读取并删除票据键，防止并发重复消费。
        try {
            // 执行原子消费脚本，成功时返回原值并在 Redis 中删除该键。
            payload = redisTemplate.execute(CONSUME_SCRIPT, List.of(ticketKey(ticket)));
        } catch (DataAccessException exception) {
            // Redis 访问失败属于认证链路依赖不可用，不能降级为放行。
            log.warn("数字大屏票据消费失败: {}", exception.getClass().getSimpleName());
            // 抛出依赖不可用异常，交由上层映射为关闭码或 HTTP 503。
            throw unavailable();
        }
        // 键不存在或值为空说明票据无效、已过期或已被消费。
        if (payload == null || payload.isBlank()) {
            // 返回空结果表示票据不可用。
            return Optional.empty();
        }
        // 尝试把 Redis 中的 JSON 载荷解析回票据身份对象。
        try {
            // 反序列化载荷，得到用户 ID 与会话 ID。
            DashboardTicket value = objectMapper.readValue(payload, DashboardTicket.class);
            // 身份字段缺失的载荷视为无效票据，避免后续校验空指针。
            if (value.userId() == null || value.sessionId() == null || value.sessionId().isBlank()) {
                // 载荷不完整，返回空结果。
                return Optional.empty();
            }
            // 身份完整时返回票据对象，供连接建立阶段继续校验会话和权限。
            return Optional.of(value);
        } catch (JsonProcessingException exception) {
            // 载荷不是合法 JSON 或字段格式不匹配时视为无效票据。
            log.warn("数字大屏票据内容无法解析");
            // 解析失败返回空结果。
            return Optional.empty();
        }
    }

    /** 拼接票据在 Redis 中的完整键名。 */
    private String ticketKey(String ticket) {
        // 用统一前缀拼接票据字符串，形成 Redis 中唯一的票据键。
        return TICKET_KEY_PREFIX + ticket;
    }

    /** 构造票据服务依赖不可用异常，复用认证/幂等依赖不可用错误码（HTTP 503）。 */
    private BizException unavailable() {
        // 复用 50003 依赖不可用错误码构造业务异常，提示调用方可重试。
        return new BizException(
                // 使用认证/幂等依赖不可用的业务错误码。
                ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(),
                // 面向调用方的错误提示。
                "数字大屏实时连接服务暂不可用"
        );
    }
}
