package com.campus.contest.module.system.service;

import com.campus.contest.module.system.dto.ProfileUpdateRequest;
import com.campus.contest.module.system.vo.CurrentUserVO;
import com.campus.contest.module.system.vo.IdVersionVO;

/**
 * 个人档案（BIZ-PROFILE-001 / EP-003 档案字段适配 / EP-004）。
 *
 * 本任务只开放“本人查看和修改本人档案”：
 * - 学生可维护姓名、学校、学号、学院、专业、年级；
 * - 教师可维护姓名、学校、学院、职称；
 * - 学校的可选项与审核状态由公共 SchoolAffiliationService 提供，档案接口不自造学校接口；
 * - 账号状态、角色、权限、密码和登录方式不属于个人档案，接口不提供任何修改入口。
 */
public interface ProfileService {

    /**
     * 为 EP-003 响应补齐角色对应的档案字段与最新 version。
     *
     * 由 UserController 在调用 {@link UserAccessService#currentUserProfile()} 后执行，
     * 这样 EP-005/EP-007 的既有用户管理逻辑保持不变。
     */
    void applyProfileFields(CurrentUserVO vo);

    /**
     * EP-004 修改当前登录用户的个人档案。
     *
     * <p>Idempotency-Key 按 OpenAPI 契约为必填请求头。Controller 形参保持
     * {@code required = false} 以保证请求能进入 Service，由本方法统一校验
     * 缺失、空白与长度（非法时返回 400/10001），并在同一用户、同一内容重放时
     * 只生效一次。
     *
     * @param request        档案修改请求，必须携带 version
     * @param idempotencyKey 必填的 Idempotency-Key，由 Controller 透传请求头
     * @return 用户 ID 与更新后的 version
     */
    IdVersionVO updateMyProfile(ProfileUpdateRequest request, String idempotencyKey);
}
