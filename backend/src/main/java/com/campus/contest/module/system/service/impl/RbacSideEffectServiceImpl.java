package com.campus.contest.module.system.service.impl;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.service.AuditLogService;
import com.campus.contest.module.system.service.RbacSideEffectService;
import com.campus.contest.security.SessionRevocationService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;

/**
 * RBAC 审计与会话撤销实现（对应接口 {@link RbacSideEffectService}）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 → system 模块公共副作用实现层。</li>
 *   <li>依赖：{@link AuditLogService}（写 sys_oper_log 审计表）、
 *       {@link SessionRevocationService}（同学 1 提供的 Redis 会话撤销服务）。</li>
 *   <li>方法分组：
 *       <ul>
 *         <li>对外入口：{@link #audit}（写 RBAC 审计）、{@link #revokeSessionsOfUsers}（批量撤销会话）、
 *             {@link #clientIp()}（取客户端 IP）；</li>
 *         <li>私有辅助：{@link #revokeWithRetry}（单个用户重试撤销）、
 *             {@link #recordRevocationFailure}（写撤销失败审计）、
 *             {@link #currentRequest}/{@link #requestUri}/{@link #requestMethod}（取当前请求信息）、
 *             {@link #sessionRevocationUnavailable}（构造 503 异常）。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>执行顺序</b>严格遵循 contract.md 第九节：先由 RoleServiceImpl / UserAccessServiceImpl 完成
 *       MySQL 事务提交，再调用本类撤销 Redis 会话，保证「数据库已生效」后才让旧 JWT 失效。</li>
 *   <li><b>审计降级</b>：{@link #audit} 写入失败只记录 WARN 告警，不改变已提交的业务结果；
 *       但每次失败都会把失败轨迹（SESSION_REVOCATION_FAILED / pending_retry）记一条审计。</li>
 *   <li><b>有限重试</b>：单个用户最多尝试 3 次（{@code REVOKE_MAX_ATTEMPTS}），
 *       无论是业务异常 BizException 还是 Redis 连接类 RuntimeException 都按可重试处理。</li>
 *   <li><b>尽力撤销全部目标</b>：某个用户撤销失败后不立即中断，而是继续处理后面的用户，
 *       最后只要存在失败就统一抛 HTTP 503 + 50003（AUTH_IDEMPOTENCY_UNAVAILABLE），
 *       避免「前一个用户失败导致后面用户旧会话继续有效」的漏网情况。</li>
 *   <li><b>请求上下文</b>：通过 RequestContextHolder 取当前 HttpServletRequest，
 *       非 Web 上下文（如单元测试直接调用）时各字段返回 null，不抛异常。</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RbacSideEffectServiceImpl implements RbacSideEffectService {

    /** 单个用户撤销会话的最大尝试次数。 */
    private static final int REVOKE_MAX_ATTEMPTS = 3;
    /** 审计日志的模块标识。 */
    private static final String MODULE = "RBAC";
    /** 会话撤销失败审计的操作名。 */
    private static final String SESSION_REVOCATION_FAILED = "SESSION_REVOCATION_FAILED";

    /** 审计日志服务：写入 sys_oper_log。 */
    private final AuditLogService auditLogService;
    /** 会话撤销服务：由安全模块提供，负责删除 Redis 中某用户的全部会话。 */
    private final SessionRevocationService sessionRevocationService;

    /**
     * 记录一条 RBAC 审计日志。
     *
     * <p>实现：把操作人、模块、操作名、当前请求 URI/Method、参数 JSON、客户端 IP、
     * 耗时（这里固定填 0）与结果码组装成 AuditLogCommand 交给审计服务；
     * 任何运行时异常都被吞掉并打 WARN，保证审计失败不影响已提交业务结果。</p>
     */
    @Override
    public void audit(Long operatorId, String operation, String params, Integer result) {
        try {
            // 组装审计命令并写入审计日志
            auditLogService.record(new AuditLogCommand(
                    operatorId, // 操作人 ID
                    MODULE, // 模块：RBAC
                    operation, // 操作名
                    requestUri(), // 当前请求 URI（非 Web 上下文为 null）
                    requestMethod(), // 当前请求方法（非 Web 上下文为 null）
                    params, // 已脱敏的参数 JSON
                    clientIp(), // 客户端 IP（非 Web 上下文为 null）
                    0, // 耗时毫秒，RBAC 侧统一记 0
                    result == null ? 0 : result, // 结果码，null 按成功 0 处理
                    null // 扩展保留字段
            ));
        } catch (RuntimeException e) {
            // 审计失败不改变已提交的业务结果，只记录告警
            log.warn("RBAC 审计写入失败: operation={}, error={}", operation, e.getClass().getSimpleName());
        }
    }

    /**
     * 批量撤销指定用户的全部 Redis 会话。
     *
     * <p>实现：先对 userIds 去重、剔除 null；对每个用户调用 revokeWithRetry，
     * 某个用户失败时标记 anyFailure 但继续处理其余用户；
     * 全部处理完后只要存在失败就抛 503 业务异常。</p>
     */
    @Override
    public void revokeSessionsOfUsers(Collection<Long> userIds, String operation) {
        // 入参为空直接返回，不做任何事
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        // 去重并剔除 null 用户 ID
        Collection<Long> targets = new LinkedHashSet<>(userIds);
        targets.removeIf(Objects::isNull);
        // 清洗后为空同样直接返回
        if (targets.isEmpty()) {
            return;
        }

        // 标记是否存在失败用户，并记录最后一个失败的用户 ID 用于日志
        boolean anyFailure = false;
        Long lastFailedUserId = null;
        // 逐个目标用户尝试撤销（失败不中断后续用户）
        for (Long userId : targets) {
            if (!revokeWithRetry(userId, operation)) {
                anyFailure = true;
                lastFailedUserId = userId;
            }
        }
        // 只要存在失败就统一抛 503，提示调用方“权限已更新但部分旧会话可能未失效”
        if (anyFailure) {
            log.error("会话撤销存在失败用户，已尽力处理其余目标：lastFailedUserId={}, operation={}",
                    lastFailedUserId, operation);
            throw sessionRevocationUnavailable();
        }
    }

    /**
     * 单个用户最多重试 REVOKE_MAX_ATTEMPTS 次；失败返回 false，由调用方汇总后统一抛 503。
     *
     * <p>实现：循环尝试调用 sessionRevocationService.revokeAllSessions(userId)；
     * 成功立即返回 true；捕获 BizException（含错误码）或 RuntimeException（Redis 连接异常等）
     * 都记录失败审计后继续下一次尝试。</p>
     */
    private boolean revokeWithRetry(Long userId, String operation) {
        // 第 1..3 次尝试
        for (int attempt = 1; attempt <= REVOKE_MAX_ATTEMPTS; attempt++) {
            try {
                // 调用安全模块撤销该用户全部 Redis 会话
                sessionRevocationService.revokeAllSessions(userId);
                // 成功即结束重试
                return true;
            } catch (BizException e) {
                // 业务异常：记录错误码并写入一条撤销失败审计（保留重试轨迹）
                log.warn("会话撤销失败，用户={}，第 {} 次尝试，code={}", userId, attempt, e.getCode());
                recordRevocationFailure(userId, operation, e);
            } catch (RuntimeException e) {
                // Redis 连接类异常同样按可重试处理，不能让一个用户的异常吞掉后续用户
                log.warn("会话撤销异常，用户={}，第 {} 次尝试，error={}",
                        userId, attempt, e.getClass().getSimpleName());
                // 非 BizException 时错误码取统一不可用码
                recordRevocationFailure(userId, operation, null);
            }
        }
        // 达到最大次数仍失败，返回 false 由外层汇总
        return false;
    }

    /**
     * 写入一条「会话撤销失败」审计，状态为 pending_retry，记录触发操作与错误码。
     * 审计本身写入失败时只打告警，不影响重试流程。
     */
    private void recordRevocationFailure(Long userId, String operation, BizException failure) {
        try {
            // 组装并写入失败审计：操作人为受影响用户，结果码取 Biz 错误码或统一不可用码
            auditLogService.record(new AuditLogCommand(
                    userId,
                    MODULE,
                    SESSION_REVOCATION_FAILED,
                    requestUri(),
                    requestMethod(),
                    "{\"operation\":\"" + operation + "\",\"state\":\"pending_retry\"}",
                    clientIp(),
                    0,
                    failure == null
                            ? ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode()
                            : failure.getCode(),
                    null
            ));
        } catch (RuntimeException e) {
            // 失败审计写入异常不影响主流程
            log.warn("会话撤销失败审计写入失败: {}", e.getClass().getSimpleName());
        }
    }

    /** 取当前线程绑定的 HttpServletRequest；非 Web 请求上下文返回 null。 */
    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }

    /** 当前请求的 URI，非 Web 上下文返回 null。 */
    private String requestUri() {
        HttpServletRequest request = currentRequest();
        return request == null ? null : request.getRequestURI();
    }

    /** 当前请求的 HTTP 方法，非 Web 上下文返回 null。 */
    private String requestMethod() {
        HttpServletRequest request = currentRequest();
        return request == null ? null : request.getMethod();
    }

    /** 与各 Controller 取 clientIp 的方式保持一致；非 Web 上下文返回 null */
    @Override
    public String clientIp() {
        // 直接取 request.getRemoteAddr()，与项目中其它审计记录口径一致
        HttpServletRequest request = currentRequest();
        return request == null ? null : request.getRemoteAddr();
    }

    /** 构造「会话撤销不可用」业务异常：错误码 AUTH_IDEMPOTENCY_UNAVAILABLE 对应 HTTP 503。 */
    private BizException sessionRevocationUnavailable() {
        return new BizException(
                ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(),
                "角色或权限已更新，但会话撤销失败，请稍后重试"
        );
    }
}