package com.campus.contest.module.system.service;

import java.util.Collection;

/**
 * RBAC 写操作的公共副作用服务接口：审计日志、请求上下文和统一会话撤销。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 → system 模块服务接口，实现类为 {@code RbacSideEffectServiceImpl}。</li>
 *   <li>被谁调用：RoleServiceImpl、UserAccessServiceImpl 在写操作完成（事务提交）后调用。</li>
 *   <li>方法结构：{@link #audit} 写 RBAC 审计；{@link #revokeSessionsOfUsers} 撤销用户会话；
 *       {@link #clientIp()} 提供客户端 IP 给审计记录。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>本接口只允许调用同学 1 提供的 {@code SessionRevocationService}，
 *       不实现第二套 Redis 会话撤销逻辑；</li>
 *   <li>撤销失败时按契约做有限次重试，仍失败则记录 SESSION_REVOCATION_FAILED
 *       并抛 HTTP 503 + 50003，让调用方知道「角色已更新但旧会话可能仍有效」。</li>
 * </ul>
 */
public interface RbacSideEffectService {

    /**
     * 记录一条 RBAC 审计日志。
     *
     * <p>params 必须是脱敏后的 JSON，不能包含密码、OTP、JWT 或 Refresh Token；
     * 审计失败不改变已提交的业务结果，只记录告警。</p>
     *
     * @param operatorId 操作人用户 ID
     * @param operation  操作标识（如 ROLE_CREATE / RBAC_ROLE_UPDATE）
     * @param params     脱敏后的审计参数 JSON
     * @param result     业务结果码，0 表示成功
     */
    void audit(Long operatorId, String operation, String params, Integer result);

    /**
     * 数据库事务提交后撤销指定用户的全部 Redis 会话。
     *
     * <p>撤销失败时按 contract.md 要求做有限次重试，仍失败则记录 SESSION_REVOCATION_FAILED
     * 并抛 HTTP 503 + 50003。</p>
     *
     * @param userIds   需要撤销会话的用户 ID 集合
     * @param operation 触发撤销的操作标识，写入失败审计
     */
    void revokeSessionsOfUsers(Collection<Long> userIds, String operation);

    /**
     * 当前请求的客户端 IP，非 Web 上下文时返回 null。
     *
     * @return 客户端 IP 或 null
     */
    String clientIp();
}