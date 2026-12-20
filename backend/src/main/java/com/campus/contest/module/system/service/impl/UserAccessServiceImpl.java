package com.campus.contest.module.system.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.system.dto.AuthorizationSnapshot;
import com.campus.contest.module.system.dto.UserAccessUpdateRequest;
import com.campus.contest.module.system.dto.UserPageQuery;
import com.campus.contest.module.system.entity.SysRoleDO;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.entity.SysUserRoleDO;
import com.campus.contest.module.system.mapper.SysRoleMapper;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.system.mapper.SysUserRoleMapper;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.module.system.service.RbacSideEffectService;
import com.campus.contest.module.system.service.UserAccessService;
import com.campus.contest.module.system.vo.CurrentUserVO;
import com.campus.contest.module.system.vo.IdVersionVO;
import com.campus.contest.module.system.vo.UserItemVO;
import com.campus.contest.module.system.vo.UserPageVO;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 用户列表与用户角色分配实现（对应接口 {@link UserAccessService}）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 → system 模块服务实现层（EP-003 / EP-005 / EP-007）。</li>
 *   <li>依赖的组件：
 *       <ul>
 *         <li>数据访问：{@link SysUserMapper}（sys_user）、{@link SysRoleMapper}（sys_role）、
 *             {@link SysUserRoleMapper}（sys_user_role，使用自定义 upsert/delete 语句）；</li>
 *         <li>公共服务：{@link AuthorizationSnapshotService}（授权快照）、{@link RbacSideEffectService}（审计 + 会话撤销）、
 *             {@link IdempotencyService}（幂等执行）、{@link CurrentUserProvider}（当前操作人）、
 *             {@link TransactionTemplate}（编程式事务）、{@link ObjectMapper}（审计参数序列化）。</li>
 *       </ul>
 *   </li>
 *   <li>方法分组：
 *       <ol>
 *         <li>对外入口：currentUserProfile（EP-003）、pageUsers（EP-005）、updateUserAccess（EP-007）；</li>
 *         <li>写操作实现：doUpdateUserAccess —— 事务内乐观锁更新 + 重建基础角色；</li>
 *         <li>查询辅助：requireUser、normalizeRoleCodes、resolveRoleIds、userIdsOfType、parseSkillTags、
 *             effectiveUserRoleLinks、effectiveRoleGrants、isEffectiveGrant、isBaseGrant、mergedRoleCodes、
 *             roleCodesOf、summarizeRoleLinks、codesByRoleIds、toItems、deriveUserType、applySort；</li>
 *         <li>工具：params（JSON 序列化）与异常构造方法。</li>
 *       </ol>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>user_type 推导</b>：user_type 不是库内字段，而是由用户当前有效角色按
 *       ADMIN &gt; TEACHER &gt; REVIEWER &gt; STUDENT 的优先级推导；用户列表按 user_type 筛选时，
 *       先把该类型对应的角色 ID 查出，再把这些用户 ID 作为 IN 条件过滤 sys_user。</li>
 *   <li><b>“有效授权”口径</b>：sys_user_role 关联只有同时满足 status = 1（有效）、deleted = 0（未删除）、
 *       valid_from 已开始（或为空）、valid_to 未过期（或为空）才算有效；所有角色查询都会叠加这四个条件，
 *       避免过期或停用的授权继续生效。</li>
 *   <li><b>PATCH 用户角色与状态</b>：status 和 role_codes 可以只提交一项。更新时在一个显式事务
 *       （{@link TransactionTemplate}）内完成：先按 version 乐观锁更新 sys_user（影响行数 != 1 抛 409），
 *       再用自定义 SQL {@code upsertBaseRole} 逐个插入基础角色、用 {@code deleteBaseRolesExcept}
 *       软删除不再保留的基础角色关联。只改动基础（GLOBAL 作用域）角色，保留该用户已有的定向作用域角色。</li>
 *   <li><b>幂等</b>：EP-007 写接口要求 Idempotency-Key 必填，入口先校验存在、非空白、不超过 64 位
 *       （否则 400 + 10001），再以「用户作用域 + 操作名 + 请求指纹」交给幂等执行器，
 *       避免重试时重复改角色并重复撤销会话。</li>
 *   <li><b>会话撤销</b>：事务完成后写审计；若角色集合或账号状态真的发生变化，
 *       调用 {@link RbacSideEffectService#revokeSessionsOfUsers} 撤销该用户全部旧会话，使旧 JWT 立即失效。</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class UserAccessServiceImpl implements UserAccessService {

    /** 用户列表默认页码。 */
    private static final int DEFAULT_PAGE = 1;
    /** 用户列表默认每页条数。 */
    private static final int DEFAULT_SIZE = 20;
    /** 用户列表每页最大条数，防止一次拉取过多数据。 */
    private static final int MAX_SIZE = 100;
    /** 幂等结果缓存时长：24 小时。 */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    /** 幂等操作名：修改用户状态与角色。 */
    private static final String OP_UPDATE = "RBAC_USER_ACCESS_UPDATE";
    /** sys_user_role.status：1 = 有效授权。 */
    private static final int GRANT_ACTIVE = 1;
    /** deleted 标志：0 = 未删除。 */
    private static final int NOT_DELETED = 0;
    /** 基础角色的作用域类型：GLOBAL（全局，不限定具体组织/赛事）。 */
    private static final String BASE_SCOPE_TYPE = "GLOBAL";
    /** 基础角色的作用域 ID：0。 */
    private static final long BASE_SCOPE_ID = 0L;

    /** user_type 推导优先级：命中越靠前越优先。 */
    private static final List<String> TYPE_PRIORITY = List.of("ADMIN", "TEACHER", "REVIEWER", "STUDENT");

    /** 用户表 Mapper。 */
    private final SysUserMapper userMapper;
    /** 角色表 Mapper。 */
    private final SysRoleMapper roleMapper;
    /** 用户-角色关联表 Mapper（包含自定义 upsert / delete 语句）。 */
    private final SysUserRoleMapper userRoleMapper;
    /** 幂等服务。 */
    private final IdempotencyService idempotencyService;
    /** 公共副作用服务：审计日志与 Redis 会话撤销。 */
    private final RbacSideEffectService sideEffectService;
    /** 当前登录用户提供者。 */
    private final CurrentUserProvider currentUserProvider;
    /** 编程式事务模板：包住“更新用户 + 重建基础角色”。 */
    private final TransactionTemplate transactionTemplate;
    /** JSON 序列化器。 */
    private final ObjectMapper objectMapper;
    /** 授权快照服务：与登录写入 Redis 会话的快照同源。 */
    private final AuthorizationSnapshotService authorizationSnapshotService;

    // ------------------------------------------------------------------
    // EP-003 当前用户
    // ------------------------------------------------------------------

    /**
     * EP-003：返回登录用户档案、角色、数据范围与权限摘要。
     *
     * <p>实现：从授权快照服务加载当前用户的角色、数据范围与权限编码（与登录会话同源）→
     * 查 sys_user 取基础档案字段 → 组装 CurrentUserVO。roleCodes 转成数组后按优先级推导 user_type。</p>
     *
     * <p>档案字段取自 sys_user；角色、权限、数据范围统一取自 AuthorizationSnapshotService，
     * 与登录时写进 Redis 会话的快照同源，避免前端展示的权限和后端实际授权不一致。</p>
     */
    @Override
    public CurrentUserVO currentUserProfile() {
        // 取当前登录用户 ID（未认证会抛 401）
        Long userId = currentUserProvider.requireUserId();
        // 角色、权限、数据范围统一走登录时使用的同一份快照实现，
        // 避免这里再写一套 sys_user_role / sys_role_menu 的组装逻辑而和会话不一致。
        AuthorizationSnapshot snapshot = authorizationSnapshotService.loadRequired(userId);
        // 按快照里的用户 ID 查询 sys_user 基础档案
        SysUserDO user = userMapper.selectById(snapshot.userId());
        // 快照用户已不存在（被删除等）→ 视为未认证
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED.getCode(), "账号或凭证不正确");
        }

        // 组装当前用户视图：基础字段 + 快照中的角色、数据范围、权限
        CurrentUserVO vo = new CurrentUserVO();
        vo.setId(String.valueOf(user.getId()));
        vo.setUsername(user.getUsername());
        vo.setRealName(user.getRealName());
        // user_type 由角色集合按 ADMIN > TEACHER > REVIEWER > STUDENT 优先级推导
        vo.setUserType(deriveUserType(new ArrayList<>(snapshot.roleCodes())));
        vo.setCollege(user.getCollege());
        vo.setMajor(user.getMajor());
        vo.setGrade(user.getGrade());
        // skill_tags 库内为分隔字符串，转换为数组返回
        vo.setSkillTags(parseSkillTags(user.getSkillTags()));
        vo.setRoles(new ArrayList<>(snapshot.roleCodes()));
        vo.setDataScopes(new ArrayList<>(snapshot.dataScopes()));
        vo.setPermissions(new ArrayList<>(snapshot.permissionCodes()));
        return vo;
    }

    /**
     * EP-005 用户列表。
     *
     * <p>实现：① 规范化分页参数并校验范围 → ② 依次拼接 username 模糊、status 精确、
     * user_type 推导筛选条件 → ③ 按白名单排序 → ④ 分页查询 sys_user
     * → ⑤ 批量查这些用户的有效角色并转换为 UserItemVO。</p>
     */
    @Override
    public UserPageVO pageUsers(UserPageQuery query) {
        // 查询条件为 null 时用空对象兜底，后续各字段按缺省值处理
        UserPageQuery condition = query == null ? new UserPageQuery() : query;
        // 页码缺省为 1，每页条数缺省为 20
        int page = condition.getPage() == null ? DEFAULT_PAGE : condition.getPage();
        int size = condition.getSize() == null ? DEFAULT_SIZE : condition.getSize();
        // 分页参数边界校验
        if (page < 1) {
            throw invalidParam("page 必须大于等于 1");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw invalidParam("size 必须为 1-" + MAX_SIZE);
        }

        // 构造 lambda 条件构造器
        LambdaQueryWrapper<SysUserDO> wrapper = Wrappers.lambdaQuery();
        // 用户名筛选：有文本才拼接，使用 like 模糊匹配（trim 后匹配）
        if (StringUtils.hasText(condition.getUsername())) {
            wrapper.like(SysUserDO::getUsername, condition.getUsername().trim());
        }
        // 状态筛选：只允许 0 或 1，然后精确匹配
        if (condition.getStatus() != null) {
            if (condition.getStatus() != 0 && condition.getStatus() != 1) {
                throw invalidParam("status 只能是 0 或 1");
            }
            wrapper.eq(SysUserDO::getStatus, condition.getStatus());
        }
        // 用户类型筛选：user_type 不是库内字段，先查该角色下的有效用户 ID，再转成 id IN 条件
        if (StringUtils.hasText(condition.getUserType())) {
            List<Long> userIds = userIdsOfType(condition.getUserType().trim().toUpperCase(Locale.ROOT));
            // 该类型下没有任何用户 → 直接返回空分页结果，不必再查库
            if (userIds.isEmpty()) {
                return UserPageVO.empty(page, size);
            }
            wrapper.in(SysUserDO::getId, userIds);
        }
        // 排序：只接受白名单字段，- 前缀表示降序
        applySort(wrapper, condition.getSort());

        // 分页查询用户表（MyBatis-Plus 分页插件自动过滤逻辑删除）
        IPage<SysUserDO> paged = userMapper.selectPage(new Page<>(page, size), wrapper);
        // 批量把实体转为列表项（含角色与推导的 user_type）
        List<UserItemVO> items = toItems(paged.getRecords());
        // 总记录数与是否还有下一页
        long total = paged.getTotal();
        boolean hasMore = (long) page * size < total;
        // 返回分页视图
        return new UserPageVO(items, total, page, size, hasMore);
    }

    /**
     * EP-007 修改用户状态和角色。
     *
     * <p>实现步骤：① 校验目标用户 ID、请求体、version、status 取值与“至少提交一项”
     * → ② 归一化 role_codes → ③ 取操作人并校验幂等键必填 → ④ 构造指纹
     * → ⑤ 幂等执行 doUpdateUserAccess。</p>
     */
    @Override
    public IdVersionVO updateUserAccess(
            Long userId,
            UserAccessUpdateRequest request,
            String idempotencyKey
    ) {
        // ① 路径参数与请求体非空校验
        if (userId == null) {
            throw invalidParam("user_id 不能为空");
        }
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        // ① 版本号必填非负（DTO 已有注解，这里对内部调用兜底）
        if (request.getVersion() == null || request.getVersion() < 0) {
            throw invalidParam("version 必须为非负整数");
        }
        // ① 局部更新：状态和角色至少提交一项
        if (request.getStatus() == null && request.getRoleCodes() == null) {
            throw invalidParam("status 与 role_codes 至少提交一项");
        }
        // ① status 只允许 0 / 1
        Integer status = request.getStatus();
        if (status != null && status != 0 && status != 1) {
            throw invalidParam("status 只能是 0 或 1");
        }
        // ② 提交了 role_codes 才归一化校验；未提交保持 null 表示不改角色
        List<String> roleCodes = request.getRoleCodes() == null
                ? null
                : normalizeRoleCodes(request.getRoleCodes());

        // ③ 取当前操作人 ID（用于审计与幂等作用域）
        Long operatorId = currentUserProvider.requireUserId();
        // PATCH /users/{user_id} 在 OpenAPI 中 x-idempotency = 是，且 Idempotency-Key 为必填，
        // 因此这里不再允许“缺 key 直接写库”，否则重试会重复改角色并重复撤会话。
        if (!StringUtils.hasText(idempotencyKey)) {
            throw invalidParam("缺少 Idempotency-Key 请求头");
        }
        // 幂等键 trim 后长度不能超过 64
        String key = idempotencyKey.trim();
        if (key.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }

        // ④ 请求指纹：记录目标用户、状态、角色集合与版本，用于幂等判定
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("user_id", String.valueOf(userId));
        fingerprint.put("status", status);
        fingerprint.put("role_codes", roleCodes);
        fingerprint.put("version", request.getVersion());

        // ⑤ 幂等执行 doUpdateUserAccess：用户作用域隔离，重放直接返回上次结果
        return idempotencyService.execute(
                new IdempotencyScope(IdempotencyScope.PrincipalType.USER, String.valueOf(operatorId)),
                OP_UPDATE,
                key,
                fingerprint,
                IDEMPOTENCY_TTL,
                IdVersionVO.class,
                () -> doUpdateUserAccess(userId, status, roleCodes, request.getVersion(), operatorId)
        );
    }

    // ------------------------------------------------------------------
    // 写操作实现
    // ------------------------------------------------------------------

    /**
     * 修改用户状态和角色的真正写库逻辑（仅在幂等首次请求时执行）。
     *
     * <p>实现：① 读取目标用户与其当前有效角色（同时作为审计 before）
     * → ② 把 role_codes 解析为角色 ID 列表，确认角色全部存在
     * → ③ 显式事务内：按 version 乐观锁更新 sys_user，若提交了角色则逐个 upsert 基础角色并软删不再保留的基础角色
     * → ④ 组装审计 after（合并保留的定向作用域角色）并写审计
     * → ⑤ 若角色或状态真的发生变化，撤销该用户全部旧会话。</p>
     */
    private IdVersionVO doUpdateUserAccess(
            Long userId,
            Integer status,
            List<String> roleCodes,
            Integer version,
            Long operatorId
    ) {
        // ① 确认目标用户存在
        SysUserDO existing = requireUser(userId);
        // ① 汇总该用户当前的有效角色授权（含基础角色与定向作用域角色）
        RoleAssignments beforeAssignments = summarizeRoleLinks(effectiveUserRoleLinks(userId));
        List<String> beforeRoles = beforeAssignments.allRoleCodes()
                .getOrDefault(userId, List.of());
        List<String> preservedScopedRoles = beforeAssignments.scopedRoleCodes()
                .getOrDefault(userId, List.of());
        // ① 审计 before 快照：用户 ID、状态、角色集合与版本
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("user_id", String.valueOf(userId));
        before.put("status", existing.getStatus());
        before.put("role_codes", beforeRoles);
        before.put("version", existing.getVersion());

        // ② 解析角色编码为角色 ID 列表（null 表示本次不改角色）；有不存在角色会抛 400
        List<Long> roleIds = roleCodes == null ? null : resolveRoleIds(roleCodes);

        // ③ 显式事务：用户状态与角色关联必须原子更新，避免“状态改了角色没改”
        Long newVersion = transactionTemplate.execute(txStatus -> {
            // 构造更新实体：只填主键、状态、审计字段与前端回传的 version
            SysUserDO update = new SysUserDO();
            update.setId(userId);
            update.setStatus(status);
            update.setUpdatedAt(LocalDateTime.now());
            update.setUpdatedBy(operatorId);
            update.setVersion(version); // WHERE version = ? 乐观锁
            // 乐观锁更新用户表
            int rows = userMapper.updateById(update);
            // 影响行数不为 1 → 版本冲突，抛 409 回滚事务
            if (rows != 1) {
                throw versionConflict();
            }
            // 提交了角色列表才重建基础角色关联
            if (roleIds != null) {
                // 逐个插入或恢复基础角色关联（upsert，已存在则恢复为有效）
                for (Long roleId : roleIds) {
                    userRoleMapper.upsertBaseRole(userId, roleId, operatorId);
                }
                // 把不在本次提交集合内的其他基础角色关联软删除（定向作用域角色不受影响）
                userRoleMapper.deleteBaseRolesExcept(userId, roleIds, operatorId);
            }
            // 返回新版本号给事务外使用
            return (long) (version + 1);
        });
        // 防御性检查：事务未返回结果按系统错误处理
        if (newVersion == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "用户更新事务未返回结果");
        }

        // ④ 计算生效状态与生效后的角色集合：未提交的部分沿用原值
        Integer effectiveStatus = status == null ? existing.getStatus() : status;
        List<String> afterRoles = roleCodes == null
                ? beforeRoles
                : mergedRoleCodes(roleCodes, preservedScopedRoles);
        // 组装审计 after 快照
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("user_id", String.valueOf(userId));
        after.put("status", effectiveStatus);
        after.put("role_codes", afterRoles);
        after.put("version", newVersion);

        // 写 RBAC 审计日志：记录 before / after
        sideEffectService.audit(
                operatorId,
                "USER_ACCESS_UPDATE",
                params(Map.of("before", before, "after", after)),
                0
        );

        // ⑤ 判断角色集合或状态是否真的发生变化（比较集合而非顺序）
        boolean rolesChanged = roleCodes != null && !new LinkedHashSet<>(beforeRoles).equals(new LinkedHashSet<>(afterRoles));
        boolean statusChanged = status != null && !Objects.equals(existing.getStatus(), status);
        if (rolesChanged || statusChanged) {
            // 角色或状态变化后，旧会话必须立即失效
            sideEffectService.revokeSessionsOfUsers(List.of(userId), "USER_ACCESS_UPDATE");
        }
        // 返回用户 ID 与更新后的版本号
        return new IdVersionVO(String.valueOf(userId), Math.toIntExact(newVersion));
    }

    // ------------------------------------------------------------------
    // 查询辅助
    // ------------------------------------------------------------------

    /** 按 ID 查用户，不存在抛 404（selectById 自动过滤逻辑删除用户）。 */
    private SysUserDO requireUser(Long userId) {
        SysUserDO user = userId == null ? null : userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), "用户不存在或对当前用户不可见");
        }
        return user;
    }

    /**
     * 归一化角色编码列表：拒绝空数组与空元素，逐个 trim 后转大写，去重并保持提交顺序。
     */
    private List<String> normalizeRoleCodes(List<String> roleCodes) {
        // 空数组不允许：至少保留一个角色
        if (roleCodes.isEmpty()) {
            throw invalidParam("role_codes 不能为空，至少保留一个角色");
        }
        // 去重并保留顺序
        Set<String> codes = new LinkedHashSet<>();
        for (String raw : roleCodes) {
            // 元素不允许 null 或纯空白
            if (raw == null || raw.isBlank()) {
                throw invalidParam("role_codes 不能包含空值");
            }
            // trim + 转大写后加入集合
            codes.add(raw.trim().toUpperCase(Locale.ROOT));
        }
        return new ArrayList<>(codes);
    }

    /**
     * 把角色编码列表解析为角色 ID 列表：任一编码不存在则返回 400；结果按角色 ID 升序排列保证顺序稳定。
     */
    private List<Long> resolveRoleIds(List<String> roleCodes) {
        // 按角色编码批量查询角色（逻辑删除角色查不到）
        List<SysRoleDO> roles = roleMapper.selectList(
                Wrappers.<SysRoleDO>lambdaQuery().in(SysRoleDO::getRoleCode, roleCodes)
        );
        // 查到的角色数量与请求编码数量不一致 → 说明存在不存在的角色编码
        if (roles.size() != roleCodes.size()) {
            throw invalidParam("role_codes 包含不存在的角色");
        }
        // 按角色 ID 升序取 ID 列表，保证重建关联时顺序稳定
        return roles.stream()
                .sorted((left, right) -> Long.compare(left.getId(), right.getId()))
                .map(SysRoleDO::getId)
                .toList();
    }

    /**
     * 查询某 user_type（即角色编码）下全部有效授权用户 ID。
     */
    private List<Long> userIdsOfType(String userType) {
        // 按角色编码查角色；没有该角色说明此类型下无用户
        SysRoleDO role = roleMapper.selectOne(
                Wrappers.<SysRoleDO>lambdaQuery().eq(SysRoleDO::getRoleCode, userType)
        );
        if (role == null) {
            return List.of();
        }
        // 构造“有效授权”公共条件，并追加 roleId 过滤
        LambdaQueryWrapper<SysUserRoleDO> grantQuery = effectiveRoleGrants();
        grantQuery.eq(SysUserRoleDO::getRoleId, role.getId());
        // 查询关联记录
        List<SysUserRoleDO> links = userRoleMapper.selectList(grantQuery);
        // 内存中再做一次有效性兜底过滤，提取去重后的 userId
        return Optional.ofNullable(links)
                .orElseGet(List::of)
                .stream()
                .filter(this::isEffectiveGrant)
                .map(SysUserRoleDO::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    /** skill_tags 在库内是逗号分隔字符串，这里转成数组；空值返回空数组而不是 null */
    private List<String> parseSkillTags(String skillTags) {
        // 空值返回空列表，避免前端拿到 null
        if (!StringUtils.hasText(skillTags)) {
            return new ArrayList<>();
        }
        List<String> tags = new ArrayList<>();
        // 支持中英文逗号与分号作为分隔符
        for (String raw : skillTags.split("[,，;；]")) {
            String tag = raw.trim();
            // 忽略空白片段
            if (!tag.isEmpty()) {
                tags.add(tag);
            }
        }
        return tags;
    }

    /** 查询某用户全部“有效”的用户-角色关联（有效授权 + 时间段内）。 */
    private List<SysUserRoleDO> effectiveUserRoleLinks(Long userId) {
        // 按公共有效条件 + userId 查询关联
        List<SysUserRoleDO> links = userRoleMapper.selectList(
                effectiveRoleGrants().eq(SysUserRoleDO::getUserId, userId)
        );
        // 内存中再过滤一次，避免自定义 SQL 与条件变化造成口径漂移
        return links == null
                ? List.of()
                : links.stream().filter(this::isEffectiveGrant).toList();
    }

    /**
     * 构造“有效授权”的公共查询条件：
     * status = 1（有效）且（valid_from 为空或 &lt;= 当前时间）且（valid_to 为空或 &gt; 当前时间）。
     */
    private LambdaQueryWrapper<SysUserRoleDO> effectiveRoleGrants() {
        LocalDateTime now = LocalDateTime.now();
        return Wrappers.<SysUserRoleDO>lambdaQuery()
                .eq(SysUserRoleDO::getStatus, GRANT_ACTIVE)
                // 生效起点：未设置或已经到达
                .and(validFrom -> validFrom.isNull(SysUserRoleDO::getValidFrom)
                        .or()
                        .le(SysUserRoleDO::getValidFrom, now))
                // 生效终点：未设置或尚未过期
                .and(validTo -> validTo.isNull(SysUserRoleDO::getValidTo)
                        .or()
                        .gt(SysUserRoleDO::getValidTo, now));
    }

    /** 内存判定一条用户-角色关联是否有效：status=1、deleted=0、当前时间落在有效时间段内。 */
    private boolean isEffectiveGrant(SysUserRoleDO link) {
        LocalDateTime now = LocalDateTime.now();
        return link != null
                && Objects.equals(GRANT_ACTIVE, link.getStatus())
                && Objects.equals(NOT_DELETED, link.getDeleted())
                && (link.getValidFrom() == null || !link.getValidFrom().isAfter(now))
                && (link.getValidTo() == null || link.getValidTo().isAfter(now));
    }

    /**
     * 判断一条用户-角色关联是否属于“基础角色”（GLOBAL 作用域）。
     * scope_type 为空按基础角色处理；scope_type 为 GLOBAL 且 scope_id 为空或 0 也按基础角色处理。
     */
    private boolean isBaseGrant(SysUserRoleDO link) {
        // scope_type 为空视为基础授权（兼容未填作用域的旧数据）
        if (!StringUtils.hasText(link.getScopeType())) {
            return true;
        }
        // 仅当作用域类型为 GLOBAL 且作用域 ID 为空或 0 时才是基础授权
        return BASE_SCOPE_TYPE.equalsIgnoreCase(link.getScopeType().trim())
                && (link.getScopeId() == null || Objects.equals(BASE_SCOPE_ID, link.getScopeId()));
    }

    /** 合并基础角色与被保留的定向作用域角色，去重并保持顺序。 */
    private List<String> mergedRoleCodes(List<String> baseRoles, List<String> scopedRoles) {
        Set<String> merged = new LinkedHashSet<>(baseRoles);
        merged.addAll(scopedRoles);
        return new ArrayList<>(merged);
    }

    /** 批量把 user_id -> role_code 列表，按 role_id 升序保持稳定顺序 */
    private Map<Long, List<String>> roleCodesOf(Collection<SysUserRoleDO> links) {
        // 直接复用汇总逻辑，只取其中的“全部角色编码”部分
        return summarizeRoleLinks(links).allRoleCodes();
    }

    /**
     * 把一批用户-角色关联汇总为两个映射：
     * allRoleCodes（用户全部有效角色编码）与 scopedRoleCodes（其中非基础/定向作用域的角色编码）。
     */
    private RoleAssignments summarizeRoleLinks(Collection<SysUserRoleDO> links) {
        // 空集合直接返回空映射
        if (links == null || links.isEmpty()) {
            return new RoleAssignments(Map.of(), Map.of());
        }
        // 收集所有涉及的 roleId（去重）
        Set<Long> roleIds = links.stream()
                .map(SysUserRoleDO::getRoleId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (roleIds.isEmpty()) {
            return new RoleAssignments(Map.of(), Map.of());
        }
        // 批量查出角色对象，建立 roleId -> 角色 的索引
        Map<Long, SysRoleDO> roleById = Optional.ofNullable(roleMapper.selectBatchIds(roleIds))
                .orElseGet(List::of)
                .stream()
                .collect(Collectors.toMap(SysRoleDO::getId, role -> role, (left, right) -> left));
        // 两个临时映射：userId -> 全部 roleId 列表；userId -> 定向作用域 roleId 列表
        Map<Long, List<Long>> allRoleIdsByUser = new LinkedHashMap<>();
        Map<Long, List<Long>> scopedRoleIdsByUser = new LinkedHashMap<>();
        for (SysUserRoleDO link : links) {
            // 跳过空壳或已失效的关联
            if (link == null
                    || link.getUserId() == null
                    || link.getRoleId() == null
                    || !isEffectiveGrant(link)) {
                continue;
            }
            // 计入“全部角色”
            allRoleIdsByUser.computeIfAbsent(link.getUserId(), key -> new ArrayList<>())
                    .add(link.getRoleId());
            // 非基础授权额外计入“定向作用域角色”
            if (!isBaseGrant(link)) {
                scopedRoleIdsByUser.computeIfAbsent(link.getUserId(), key -> new ArrayList<>())
                        .add(link.getRoleId());
            }
        }
        // 把 roleId 列表转换为按 roleId 排序的 role_code 列表
        return new RoleAssignments(
                codesByRoleIds(allRoleIdsByUser, roleById),
                codesByRoleIds(scopedRoleIdsByUser, roleById)
        );
    }

    /** 把 userId -> roleId 列表转换为 userId -> role_code 列表（去重、按 roleId 升序）。 */
    private Map<Long, List<String>> codesByRoleIds(
            Map<Long, List<Long>> roleIdsByUser,
            Map<Long, SysRoleDO> roleById
    ) {
        Map<Long, List<String>> result = new LinkedHashMap<>();
        roleIdsByUser.forEach((userId, ids) -> result.put(
                userId,
                ids.stream()
                        .distinct()
                        .sorted()
                        .map(roleById::get)
                        .filter(Objects::nonNull)
                        .map(SysRoleDO::getRoleCode)
                        .distinct()
                        .toList()
        ));
        return result;
    }

    /** 汇总结果载体：同一用户全量角色编码 + 定向作用域角色编码。 */
    private record RoleAssignments(
            Map<Long, List<String>> allRoleCodes,
            Map<Long, List<String>> scopedRoleCodes
    ) {
    }

    /**
     * 把分页查出的用户实体列表转换为 UserItemVO 列表。
     *
     * <p>实现：先一次查出这批用户所有有效角色关联，按用户汇总角色编码，
     * 再逐个组装用户项（id、用户名、姓名、状态、version、角色编码、推导的 user_type）。</p>
     */
    private List<UserItemVO> toItems(List<SysUserDO> users) {
        // 空列表直接返回
        if (users == null || users.isEmpty()) {
            return List.of();
        }
        // 收集本页用户 ID
        Set<Long> userIds = users.stream().map(SysUserDO::getId).collect(Collectors.toCollection(LinkedHashSet::new));
        // 批量查询这批用户的有效角色关联
        LambdaQueryWrapper<SysUserRoleDO> grantQuery = effectiveRoleGrants();
        grantQuery.in(SysUserRoleDO::getUserId, userIds);
        List<SysUserRoleDO> links = Optional.ofNullable(userRoleMapper.selectList(grantQuery))
                .orElseGet(List::of)
                .stream()
                .filter(this::isEffectiveGrant)
                .toList();
        // 汇总为 userId -> 角色编码列表
        Map<Long, List<String>> codesByUser = roleCodesOf(links);
        List<UserItemVO> items = new ArrayList<>(users.size());
        // 逐个用户组装展示项
        for (SysUserDO user : users) {
            UserItemVO item = new UserItemVO();
            item.setId(String.valueOf(user.getId()));
            item.setUsername(user.getUsername());
            item.setRealName(user.getRealName());
            item.setStatus(user.getStatus());
            item.setVersion(user.getVersion());
            // 该用户的有效角色编码（无角色则为空列表）
            List<String> codes = codesByUser.getOrDefault(user.getId(), List.of());
            item.setRoleCodes(new ArrayList<>(codes));
            // user_type 由角色优先级推导
            item.setUserType(deriveUserType(codes));
            items.add(item);
        }
        return items;
    }

    /** 按 ADMIN > TEACHER > REVIEWER > STUDENT 的优先级把角色编码推导成 user_type；无角色返回空串。 */
    private String deriveUserType(List<String> codes) {
        // 没有任何角色 → 返回空串
        if (codes == null || codes.isEmpty()) {
            return "";
        }
        // 按优先级依次检查，命中第一个即返回
        for (String candidate : TYPE_PRIORITY) {
            if (codes.contains(candidate)) {
                return candidate;
            }
        }
        // 只有不常见角色（非上述四种）时，取第一个角色编码作为类型
        return codes.get(0);
    }

    /**
     * 应用排序：只接受白名单字段（id、username、status、created_at、updated_at），
     * 前缀 "-" 表示降序；缺省按 id 升序；不在白名单内返回 400，杜绝 SQL 注入。
     */
    private void applySort(LambdaQueryWrapper<SysUserDO> wrapper, String sort) {
        // 缺省排序字段为 id
        String raw = StringUtils.hasText(sort) ? sort.trim() : "id";
        // "-" 前缀表示降序，否则升序
        boolean asc = !raw.startsWith("-");
        String field = asc ? raw : raw.substring(1);
        // 白名单 switch：把字段名映射到实体列引用
        switch (field) {
            case "id" -> wrapper.orderBy(true, asc, SysUserDO::getId);
            case "username" -> wrapper.orderBy(true, asc, SysUserDO::getUsername);
            case "status" -> wrapper.orderBy(true, asc, SysUserDO::getStatus);
            case "created_at" -> wrapper.orderBy(true, asc, SysUserDO::getCreatedAt);
            case "updated_at" -> wrapper.orderBy(true, asc, SysUserDO::getUpdatedAt);
            default -> throw invalidParam("sort 只支持 id、username、status、created_at、updated_at");
        }
    }

    /** 把审计参数序列化为 JSON；失败时降级返回 "{}" 并打告警。 */
    private String params(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            log.warn("审计参数序列化失败: {}", e.getClass().getSimpleName());
            return "{}";
        }
    }

    /** 构造乐观锁版本冲突业务异常（409）。 */
    private BizException versionConflict() {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), "数据已被他人修改，请刷新后重试");
    }

    /** 构造参数非法业务异常（400）。 */
    private BizException invalidParam(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }
}