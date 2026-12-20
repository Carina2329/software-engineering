package com.campus.contest.module.system.controller;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.Result;
import com.campus.contest.module.system.dto.ProfileUpdateRequest;
import com.campus.contest.module.system.dto.UserAccessUpdateRequest;
import com.campus.contest.module.system.dto.UserPageQuery;
import com.campus.contest.module.system.service.ProfileService;
import com.campus.contest.module.system.service.UserAccessService;
import com.campus.contest.module.system.vo.CurrentUserVO;
import com.campus.contest.module.system.vo.IdVersionVO;
import com.campus.contest.module.system.vo.UserPageVO;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户中心控制器（EP-003 查询当前用户、EP-004 修改当前用户档案、EP-005 查看用户、EP-007 修改用户状态和角色）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属模块：RBAC 权限 + 个人档案（system 模块接口层）。</li>
 *   <li>依赖结构：
 *       <ul>
 *         <li>{@link UserAccessService} —— 负责 EP-003 的基础档案/角色/数据范围/权限摘要、EP-005 用户分页、EP-007 用户状态与角色修改；</li>
 *         <li>{@link ProfileService} —— 负责在 EP-003 上补齐学生/教师档案字段，以及 EP-004 本人档案修改。</li>
 *       </ul>
 *   </li>
 *   <li>方法分组：
 *       <ol>
 *         <li>{@link #currentUser()} —— EP-003 GET /api/v1/users/me（已登录即可）</li>
 *         <li>{@link #updateMyProfile} —— EP-004 PATCH /api/v1/users/me（已登录即可，只能改本人）</li>
 *         <li>{@link #listUsers} —— EP-005 GET /api/v1/users（需要 system:user:list）</li>
 *         <li>{@link #updateUserAccess} —— EP-007 PATCH /api/v1/users/{user_id}（需要 system:user:update）</li>
 *       </ol>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>EP-003 为什么走两步：UserAccessService 先组装基础档案（id/username/角色/数据范围/权限），
 *       再由 ProfileService.applyProfileFields 按当前角色补齐 student_no、title、学校归属与 version。
 *       这样 EP-005 / EP-007 的既有用户管理逻辑保持不变，个人档案只是增量适配。</li>
 *   <li>EP-004 为什么没有 user_id：路径固定为 /users/me，服务端只以 Spring Security 上下文中的
 *       当前登录用户为准，因此不存在“修改他人档案”的入口（水平越权的第一道防线）。</li>
 *   <li>ProfileService 为什么用 ObjectProvider 装配：为了兼容手工 @Import 装配的测试上下文
 *       （如 RbacHttpAccessTest），生产环境由组件扫描注入真实实现；一旦缺席，
 *       GET /users/me 退化为返回 EP-003 基础字段并打印告警，PATCH /users/me 明确报错而不是静默成功。</li>
 *   <li>请求校验：EP-004 / EP-007 请求体使用 @Valid 触发 DTO 上的 Bean Validation；
 *       幂等键在 Controller 侧声明 required=false，透传到 Service 统一校验（缺失返回 400 + 10001）。</li>
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    /** 用户访问服务：负责 EP-003 基础档案、EP-005 用户列表、EP-007 用户状态与角色修改。 */
    private final UserAccessService userAccessService;

    /**
     * 个人档案服务。
     *
     * 用 ObjectProvider 而不是直接构造注入，是为了兼容 RbacHttpAccessTest 这类手工
     * {@code @Import} 装配的测试上下文（该测试文件属于其他任务的既有测试，不在本任务可修改范围）。
     * 生产环境由 Spring 组件扫描注入真实实现；一旦缺席：
     * - GET /users/me 仍返回 EP-003 基础档案，并打印告警；
     * - PATCH /users/me 直接返回明确的系统错误，不会静默成功。
     * 段欣懿合入时若已在 RbacHttpAccessTest 的 @Import 中加入 ProfileServiceImpl.class，
     * 可以把这里改回普通构造注入。
     */
    private final ProfileService profileService;

    /**
     * 构造器：显式接收 UserAccessService，并通过 ObjectProvider 安全地取出可选的 ProfileService。
     *
     * @param userAccessService      必选的用户访问服务
     * @param profileServiceProvider 个人档案服务提供者，缺失时 {@code getIfAvailable()} 返回 null
     */
    public UserController(
            UserAccessService userAccessService,
            ObjectProvider<ProfileService> profileServiceProvider
    ) {
        // 保存用户访问服务
        this.userAccessService = userAccessService;
        // 取出个人档案服务；测试上下文里未装配时为 null，后续方法做降级/报错处理
        this.profileService = profileServiceProvider.getIfAvailable();
    }

    /**
     * EP-003 查询当前用户：档案、角色、数据范围与权限摘要。
     *
     * <p>实现：先由 UserAccessService 组装基础档案（来自 Redis 会话同源的授权快照），
     * 再由 ProfileService.applyProfileFields 补齐 student_no、title、学校归属与 version，
     * 并保证只暴露当前角色可维护的字段。</p>
     */
    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()") // 只要已登录即可访问，不需要额外功能权限
    public Result<CurrentUserVO> currentUser() {
        // 第一步：由用户访问服务组装基础档案、角色、数据范围与权限
        CurrentUserVO vo = userAccessService.currentUserProfile();
        // 降级分支：个人档案服务未装配时，记录告警并直接返回基础档案
        if (profileService == null) {
            log.warn("个人档案服务未装配，GET /users/me 只返回 EP-003 基础档案字段");
            return Result.ok(vo);
        }
        // 第二步：由个人档案服务按当前角色补齐档案字段与最新版本号
        profileService.applyProfileFields(vo);
        // 返回补齐后的当前用户信息
        return Result.ok(vo);
    }

    /**
     * EP-004 修改当前用户档案。
     *
     * <p>实现：路径里没有 user_id，服务端只以 Spring Security 上下文中的当前用户为准，
     * 因此本接口不存在“修改他人档案”的入口。@Valid 先做 DTO 字段校验，
     * Idempotency-Key 透传到 Service 统一校验必填，成功后返回更新后的 version。</p>
     */
    @PatchMapping("/me")
    @PreAuthorize("isAuthenticated()") // 已登录用户只能修改自己的档案
    public Result<IdVersionVO> updateMyProfile(
            @Valid @RequestBody ProfileUpdateRequest request, // 档案修改请求体：触发 Bean Validation
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
            // 幂等键：契约必填，声明为可选透传，由 Service 统一校验并返回 400 + 10001
    ) {
        // 防御分支：个人档案服务未装配时明确报系统错误，绝不静默成功
        if (profileService == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "个人档案服务未装配");
        }
        // 委托个人档案服务修改本人档案（内部完成幂等、乐观锁、同事务审计）
        return Result.ok(profileService.updateMyProfile(request, idempotencyKey));
    }

    /**
     * EP-005 用户列表。
     *
     * <p>实现：查询条件通过 {@link UserPageQuery} 绑定（page/size/sort/username/user_type/status），
     * 由 UserAccessService 完成分页、排序白名单和 user_type 推导过滤。</p>
     */
    @GetMapping
    @PreAuthorize("hasAuthority('system:user:list')") // 功能权限：查看用户列表
    public Result<UserPageVO> listUsers(UserPageQuery query) {
        // 调用服务层按查询条件分页查询用户
        return Result.ok(userAccessService.pageUsers(query));
    }

    /**
     * EP-007 修改用户状态和角色。
     *
     * <p>实现：@Valid 校验 status 取值（0/1）、role_codes 不能为空数组、version 必填非负；
     * “status 与 role_codes 至少一项”由 Service 校验。OpenAPI 把 Idempotency-Key 标为必填，
     * 所以这里声明为可选、由 Service 统一校验后返回 400 + 10001，保持错误码风格一致。</p>
     */
    @PatchMapping("/{user_id}")
    @PreAuthorize("hasAuthority('system:user:update')") // 功能权限：修改用户状态与角色
    public Result<IdVersionVO> updateUserAccess(
            @PathVariable("user_id") Long userId, // 路径参数：被修改的目标用户 ID
            @Valid @RequestBody UserAccessUpdateRequest request, // 请求体：状态、角色编码列表与 version
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
            // 幂等键：契约必填，声明为可选透传，由 Service 统一校验
    ) {
        // 委托用户访问服务修改目标用户状态/角色，返回目标用户 ID 与新版本号
        return Result.ok(userAccessService.updateUserAccess(userId, request, idempotencyKey));
    }
}