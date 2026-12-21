package com.campus.contest.common.idempotency;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyStore.AcquireResult;
import com.campus.contest.common.idempotency.IdempotencyStore.AcquireState;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 基于 Redis 的幂等执行实现（对应接口 {@link IdempotencyService}，底层存储 {@link IdempotencyStore}）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：common 公共幂等能力，被个人档案、角色、用户授权等写接口的服务层调用。</li>
 *   <li>依赖：{@link IdempotencyStore}（Redis Hash + Lua 脚本的原子状态机）、{@link ObjectMapper}（请求指纹与结果 JSON 序列化）。</li>
 *   <li>方法：execute 两个重载（入口）→ executeAsOwner（持有者执行 action 并写结果）→ startRenewal（可选锁续租）→
 *       waitForCompleted（并发重放时轮询等待）/ deserialize / releaseSafely / buildKey / fingerprint / ownerToken / sha256 / validate。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>幂等键</b>：buildKey = "auth:idempotency:" + principalType + ":" + sha256(principalId) + ":" +
 *       sha256(operation) + ":" + sha256(idempotencyKey)，避免明文 ID 进入 Redis 键。</li>
 *   <li><b>请求指纹</b>：fingerprint(request) 用按键排序（ORDER_MAP_ENTRIES_BY_KEYS）的 JSON 再 SHA-256，
 *       同一请求体字段顺序不同也得到相同指纹；同键不同指纹 → IDEMPOTENCY_CONFLICT。</li>
 *   <li><b>状态机</b>：store.acquire 返回 ACQUIRED（首次，写入 IN_PROGRESS + ownerToken + lockTtl）→ 执行 action：
 *       成功则序列化结果并 store.complete 置为 COMPLETED（缓存 ttl 默认 24h）后返回；
 *       action 抛异常或结果序列化失败 → releaseSafely 按 ownerToken 释放锁（不缓存失败结果，允许重试）。
 *       COMPLETED → 直接反序列化缓存结果返回（不重复执行 action）；
 *       IN_PROGRESS → waitForCompleted 每 100ms 轮询一次、最多等 2s，等到结果则返回，否则冲突；
 *       FINGERPRINT_MISMATCH → 直接 IDEMPOTENCY_CONFLICT。</li>
 *   <li><b>ownerToken</b>：16 字节 SecureRandom 十六进制串，保证只有加锁者本人能 complete / renew / release。</li>
 *   <li><b>续租</b>：仅当传入 renewalInterval 时启动守护线程定时（idempotency-lock-renewal）调用 store.renew 延长处理中锁；
 *       执行结束 finally 取消。默认 30s 锁、不续租。</li>
 *   <li><b>异常口径</b>：参数不合法（key 空白/超 64 字符、ttl≤0、续租间隔≥lockTtl 等）→ INVALID_PARAM；
 *       结果反序列化失败 → AUTH_IDEMPOTENCY_UNAVAILABLE（依赖不可用 50003，HTTP 503 可重试）。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RedisIdempotencyService implements IdempotencyService {

    /** 幂等结果默认缓存时长：24 小时。 */
    private static final Duration DEFAULT_TTL = Duration.ofHours(24);
    /** 处理中锁默认有效期：30 秒。 */
    private static final Duration DEFAULT_LOCK_TTL = Duration.ofSeconds(30);
    /** 并发重放（IN_PROGRESS）时的最长等待时间：2 秒。 */
    private static final long WAIT_TIMEOUT_MILLIS = 2_000L;
    /** 并发重放时的轮询间隔：100 毫秒。 */
    private static final long POLL_INTERVAL_MILLIS = 100L;
    /** 生成 ownerToken 的安全随机源。 */
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    /** 锁续租的守护单线程调度器（仅当显式传入 renewalInterval 时使用）。 */
    private static final ScheduledExecutorService RENEWAL_EXECUTOR =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "idempotency-lock-renewal");
                thread.setDaemon(true);
                return thread;
            });

    /** Redis 幂等存储（IN_PROGRESS / COMPLETED 状态与结果）。 */
    private final IdempotencyStore store;
    /** JSON 序列化器：计算请求指纹、序列化/反序列化缓存结果。 */
    private final ObjectMapper objectMapper;

    /** 默认选项版本（锁 30 秒、不续租）：委托给带 IdempotencyExecutionOptions 的重载。 */
    @Override
    public <T> T execute(
            IdempotencyScope scope,
            String operation,
            String idempotencyKey,
            Object request,
            Duration ttl,
            Class<T> resultType,
            Supplier<T> action
    ) {
        return execute(
                scope,
                operation,
                idempotencyKey,
                request,
                ttl,
                new IdempotencyExecutionOptions(DEFAULT_LOCK_TTL, null),
                resultType,
                action
        );
    }

    /**
     * 幂等执行主流程。
     * ① 校验参数与选项 → ② 计算 Redis 键、请求指纹、本次 ownerToken → ③ store.acquire 原子抢占
     * → ④ 按 AcquireState 分派：FINGERPRINT_MISMATCH 抛冲突；COMPLETED 返回缓存结果；
     * IN_PROGRESS 轮询等待；ACQUIRED 由当前请求执行 action 并缓存结果。
     */
    @Override
    public <T> T execute(
            IdempotencyScope scope,
            String operation,
            String idempotencyKey,
            Object request,
            Duration ttl,
            IdempotencyExecutionOptions executionOptions,
            Class<T> resultType,
            Supplier<T> action
    ) {
        validate(scope, operation, idempotencyKey, resultType, action);
        Duration effectiveTtl = ttl == null ? DEFAULT_TTL : ttl;
        if (effectiveTtl.isZero() || effectiveTtl.isNegative()) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "幂等有效期必须大于 0");
        }
        IdempotencyExecutionOptions effectiveOptions = executionOptions == null
                ? new IdempotencyExecutionOptions(DEFAULT_LOCK_TTL, null)
                : executionOptions;
        validateExecutionOptions(effectiveOptions);

        String key = buildKey(scope, operation, idempotencyKey);
        String fingerprint = fingerprint(request);
        String ownerToken = ownerToken();
        AcquireResult acquired = store.acquire(
                key,
                fingerprint,
                ownerToken,
                effectiveOptions.lockTtl()
        );

        return switch (acquired.state()) {
            case FINGERPRINT_MISMATCH -> throw conflict(); // 同 Key 不同请求内容：幂等冲突
            case COMPLETED -> deserialize(acquired.resultJson(), resultType); // 已执行过：直接返回上次结果
            case IN_PROGRESS -> waitForCompleted(key, fingerprint, resultType); // 另一请求处理中：短轮询等待结果
            case ACQUIRED -> executeAsOwner( // 首次请求：执行 action 并缓存结果
                    key,
                    ownerToken,
                    effectiveTtl,
                    effectiveOptions,
                    resultType,
                    action
            );
        };
    }

    /**
     * 以持有者身份执行 action 并写入 COMPLETED 结果。
     * 实现：可选启动续租 → action.get()（失败则按 ownerToken 释放锁并原样抛出，不缓存失败）→
     * 结果转 JSON（失败同样释放锁并抛 INTERNAL_ERROR）→ store.complete 写结果：
     * 返回 false 说明锁已被他人接管或过期，抛 IDEMPOTENCY_CONFLICT → 最后反序列化为 resultType 返回；
     * finally 中取消续租任务。
     */
    private <T> T executeAsOwner(
            String key,
            String ownerToken,
            Duration ttl,
            IdempotencyExecutionOptions executionOptions,
            Class<T> resultType,
            Supplier<T> action
    ) {
        ScheduledFuture<?> renewer = startRenewal(key, ownerToken, executionOptions);
        try {
            T result;
            try {
                result = action.get();
            } catch (RuntimeException e) {
                releaseSafely(key, ownerToken, e);
                throw e;
            }

            String resultJson;
            try {
                resultJson = objectMapper.writeValueAsString(result);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                releaseSafely(key, ownerToken, e);
                throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "幂等结果无法序列化", null);
            }

            if (!store.complete(key, ownerToken, resultJson, ttl)) {
                throw conflict();
            }
            return deserialize(resultJson, resultType);
        } finally {
            if (renewer != null) {
                renewer.cancel(false);
            }
        }
    }

    /** 若配置了续租间隔，则在守护调度器上按固定频率调用 store.renew 延长处理中锁；未配置返回 null。 */
    private ScheduledFuture<?> startRenewal(
            String key,
            String ownerToken,
            IdempotencyExecutionOptions options
    ) {
        Duration interval = options.renewalInterval();
        if (interval == null) {
            return null;
        }
        long intervalMillis = interval.toMillis();
        return RENEWAL_EXECUTOR.scheduleAtFixedRate(() -> {
            try {
                if (!store.renew(key, ownerToken, options.lockTtl())) {
                    log.warn("幂等处理中锁续租失败：owner 已失效或状态已变化");
                }
            } catch (RuntimeException exception) {
                log.warn("幂等处理中锁续租异常: {}", exception.getClass().getSimpleName());
            }
        }, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * 并发重放等待：同键请求正处于 IN_PROGRESS 时，每 100ms 查一次是否已完成，最多等 2s。
     * 等到 COMPLETED 结果则反序列化返回；超时或线程被中断则抛 IDEMPOTENCY_CONFLICT（提示稍后重试/同键处理中）。
     */
    private <T> T waitForCompleted(String key, String fingerprint, Class<T> resultType) {
        long deadline = System.currentTimeMillis() + WAIT_TIMEOUT_MILLIS;
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(POLL_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw conflict();
            }
            var completed = store.completedResult(key, fingerprint);
            if (completed.isPresent()) {
                return deserialize(completed.get(), resultType);
            }
        }
        throw conflict();
    }

    /** 把缓存的 JSON 结果反序列化为 resultType；json 为空或解析失败分别按冲突 / 依赖不可用（50003）处理。 */
    private <T> T deserialize(String json, Class<T> resultType) {
        if (json == null) {
            throw conflict();
        }
        try {
            return objectMapper.readValue(json, resultType);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BizException(
                    ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(),
                    ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getMessage()
            );
        }
    }

    private void releaseSafely(String key, String ownerToken, Throwable original) {
        try {
            store.release(key, ownerToken);
        } catch (RuntimeException releaseError) {
            original.addSuppressed(releaseError);
        }
    }

    /**
     * 拼接 Redis 幂等键："auth:idempotency:" + 小写 principalType + ":" + sha256(principalId) + ":" +
     * sha256(operation) + ":" + sha256(idempotencyKey)。各段均做摘要，键长度固定且不含明文业务标识。
     */
    private String buildKey(IdempotencyScope scope, String operation, String idempotencyKey) {
        String principalType = scope.principalType().name().toLowerCase(Locale.ROOT);
        return "auth:idempotency:"
                + principalType + ":"
                + sha256(scope.principalId()) + ":"
                + sha256(operation) + ":"
                + sha256(idempotencyKey);
    }

    /**
     * 计算请求内容指纹：ObjectMapper 按键排序序列化（Map 键顺序不影响结果）后 SHA-256。
     * 请求无法序列化时抛 INVALID_PARAM。
     */
    private String fingerprint(Object request) {
        try {
            String json = objectMapper.writer()
                    .with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .writeValueAsString(request);
            return sha256(json);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "幂等请求内容无法解析");
        }
    }

    /** 生成 16 字节 SecureRandom 的 32 位十六进制 ownerToken（本次加锁请求的身份凭证）。 */
    private String ownerToken() {
        byte[] bytes = new byte[16];
        SECURE_RANDOM.nextBytes(bytes);
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte item : bytes) {
            result.append(String.format("%02x", item));
        }
        return result.toString();
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte item : bytes) {
                result.append(String.format("%02x", item));
            }
            return result.toString();
        } catch (Exception e) {
            throw new IllegalStateException("无法计算幂等摘要", e);
        }
    }

    private void validate(
            IdempotencyScope scope,
            String operation,
            String idempotencyKey,
            Class<?> resultType,
            Supplier<?> action
    ) {
        if (scope == null
                || scope.principalType() == null
                || scope.principalId() == null
                || scope.principalId().isBlank()
                || operation == null
                || operation.isBlank()
                || idempotencyKey == null
                || idempotencyKey.isBlank()
                || idempotencyKey.length() > 64
                || resultType == null
                || action == null) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "幂等参数不合法");
        }
    }

    private void validateExecutionOptions(IdempotencyExecutionOptions options) {
        if (options.lockTtl() == null
                || options.lockTtl().isZero()
                || options.lockTtl().isNegative()) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "幂等处理中锁时长必须大于 0");
        }
        Duration interval = options.renewalInterval();
        if (interval != null
                && (interval.isZero()
                || interval.isNegative()
                || interval.compareTo(options.lockTtl()) >= 0)) {
            throw new BizException(
                    ErrorCode.INVALID_PARAM.getCode(),
                    "幂等锁续租间隔必须大于 0 且小于处理中锁时长"
            );
        }
    }

    private BizException conflict() {
        return new BizException(
                ErrorCode.IDEMPOTENCY_CONFLICT.getCode(),
                ErrorCode.IDEMPOTENCY_CONFLICT.getMessage()
        );
    }
}
