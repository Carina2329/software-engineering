package com.campus.contest.module.system.service;

import com.campus.contest.module.system.dto.UserAccessUpdateRequest;
import com.campus.contest.module.system.dto.UserPageQuery;
import com.campus.contest.module.system.vo.CurrentUserVO;
import com.campus.contest.module.system.vo.IdVersionVO;
import com.campus.contest.module.system.vo.UserPageVO;

/**
 * 用户可见范围与角色分配服务接口（EP-003 / EP-005 / EP-007）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 → system 模块服务接口，实现类为
 *       {@code com.campus.contest.module.system.service.impl.UserAccessServiceImpl}。</li>
 *   <li>方法结构：
 *       <ul>
 *         <li>{@link #currentUserProfile()} —— 当前登录用户的档案、角色、数据范围与权限摘要；</li>
 *         <li>{@link #pageUsers(UserPageQuery)} —— 管理员分页查询用户；</li>
 *         <li>{@link #updateUserAccess} —— 管理员修改用户状态与角色（带幂等与乐观锁）。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>角色、权限、数据范围统一取自 AuthorizationSnapshotService（与登录写入 Redis 会话的快照同源），
 *       避免展示权限与后端授权不一致；</li>
 *   <li>user_type 不是库内字段，而是由用户当前角色按 ADMIN &gt; TEACHER &gt; REVIEWER &gt; STUDENT 推导；</li>
 *   <li>修改用户状态或角色后，实现类会在事务提交后撤销该用户的全部 Redis 会话，使旧 JWT 立即失效。</li>
 * </ul>
 */
public interface UserAccessService {

    /**
     * EP-003 查询当前用户：档案、角色、数据范围与权限摘要。
     *
     * @return 当前登录用户的基础档案信息（学生/教师扩展字段由 ProfileService 补齐）
     */
    CurrentUserVO currentUserProfile();

    /**
     * EP-005 用户列表。
     *
     * <p>支持分页、排序白名单、用户名模糊查询、用户类型推导筛选与状态筛选。</p>
     *
     * @param query 查询条件
     * @return 分页结果
     */
    UserPageVO pageUsers(UserPageQuery query);

    /**
     * EP-007 修改用户状态和角色。
     *
     * <p>实现要点：必须携带 user.version 与 Idempotency-Key；status 与 role_codes 至少提交一项；
     * 事务内做乐观锁更新并重建基础角色关联；提交后写审计并在角色/状态变化时撤销该用户旧会话。</p>
     *
     * @param userId         目标用户 ID
     * @param request        修改请求
     * @param idempotencyKey 幂等键请求头
     * @return 目标用户 ID 与更新后的 version
     */
    IdVersionVO updateUserAccess(Long userId, UserAccessUpdateRequest request, String idempotencyKey);
}