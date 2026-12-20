package com.campus.contest.module.system.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.system.dto.RoleCreateRequest;
import com.campus.contest.module.system.dto.RolePermissionUpdateRequest;
import com.campus.contest.module.system.dto.RoleUpdateRequest;
import com.campus.contest.module.system.entity.SysMenuDO;
import com.campus.contest.module.system.entity.SysRoleDO;
import com.campus.contest.module.system.entity.SysRoleMenuDO;
import com.campus.contest.module.system.entity.SysUserRoleDO;
import com.campus.contest.module.system.mapper.SysMenuMapper;
import com.campus.contest.module.system.mapper.SysRoleMapper;
import com.campus.contest.module.system.mapper.SysRoleMenuMapper;
import com.campus.contest.module.system.mapper.SysUserRoleMapper;
import com.campus.contest.module.system.service.PermissionResourceService;
import com.campus.contest.module.system.service.RbacSideEffectService;
import com.campus.contest.module.system.service.RoleService;
import com.campus.contest.module.system.vo.IdVersionVO;
import com.campus.contest.module.system.vo.RolePermissionVO;
import com.campus.contest.module.system.vo.RoleVO;
import com.campus.contest.module.system.vo.RoleVersionVO;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 角色管理与角色授权实现（对应接口 {@link RoleService}）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 → system 模块服务实现层。</li>
 *   <li>依赖的组件：
 *       <ul>
 *         <li>数据访问：{@link SysRoleMapper}（sys_role）、{@link SysRoleMenuMapper}（sys_role_menu）、
 *             {@link SysUserRoleMapper}（sys_user_role）、{@link SysMenuMapper}（sys_menu）；</li>
 *         <li>公共服务：{@link PermissionResourceService}（全量权限树）、{@link RbacSideEffectService}（审计 + 会话撤销）、
 *             {@link IdempotencyService}（幂等执行）、{@link CurrentUserProvider}（当前操作人）、
 *             {@link TransactionTemplate}（编程式事务）、{@link ObjectMapper}（审计参数序列化）。</li>
 *       </ul>
 *   </li>
 *   <li>方法分组（按调用顺序）：
 *       <ol>
 *         <li>对外入口：listRoles / createRole / updateRole / getRolePermissions / replaceRolePermissions；
 *             入口方法负责参数归一化、幂等键校验，并把真正的写库动作包进幂等执行器。</li>
 *         <li>写操作实现：doCreateRole / doUpdateRole / doReplaceRolePermissions；
 *             幂等执行器只在“首次请求”时回调这些方法。</li>
 *         <li>查询与校验：requireRole / grantedMenuIds / userIdsOfRole / existsRoleCode /
 *             ensureMenusUsable / normalizeMenuIds / normalizeCode / normalizeRoleName /
 *             normalizeDataScope / requireVersion / requireIdempotencyKey / scopeOf / roleSnapshot /
 *             params；</li>
 *         <li>异常构造：duplicateRoleCode / versionConflict / invalidParam。</li>
 *       </ol>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>幂等</b>：三个写操作都以「用户作用域的 Idempotency-Key + 操作名 + 请求指纹」调用
 *       {@link IdempotencyService#execute}。同一用户用同一个 Key 重放相同内容时直接返回上次结果；
 *       同 Key 不同内容由幂等服务判定冲突。</li>
 *   <li><b>字段归一化</b>：role_code 走正则校验；role_name 去首尾空白并限长 32；
 *       data_scope 去空白转大写后必须属于 8 个枚举值之一。DTO 注解与这里保持同一口径。</li>
 *   <li><b>唯一性</b>：创建角色前先查 role_code 是否存在，写库时再捕获 {@link DuplicateKeyException}
 *       兜底并发插入（数据库唯一索引是最后一道防线）。</li>
 *   <li><b>乐观锁</b>：修改角色与替换权限都通过 {@code updateById(entity)} 携带 version 条件；
 *       影响行数不为 1 说明版本已变化，抛 409 业务冲突（BUSINESS_CONFLICT）。</li>
 *   <li><b>事务</b>：替换权限需要「更新角色版本 + 删除旧关联 + 批量插入新关联」原子完成，
 *       使用 {@link TransactionTemplate} 显式包事务；修改角色只有单表单条 UPDATE，不需要额外事务。</li>
 *   <li><b>审计</b>：每次成功写操作调用 {@link RbacSideEffectService#audit}，只记录角色编码、名称、
 *       数据范围和权限资源 ID，不记录敏感数据。</li>
 *   <li><b>会话撤销</b>：数据范围变化（修改角色）或权限变化（替换权限）会改变用户实际可见数据，
 *       因此写库和审计完成后调用 {@link RbacSideEffectService#revokeSessionsOfUsers} 撤销该角色下所有用户的旧会话。</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RoleServiceImpl implements RoleService {

    /**
     * 合法的数据范围枚举：ALL 全部、SELF 仅本人、TEAM 本队、GUIDED 指导队伍、
     * ASSIGNED 指派评审、ORGANIZATION 本校/组织、PROVINCE 本省、EVENT 单赛事。
     */
    private static final Set<String> DATA_SCOPES = Set.of(
            "ALL",
            "SELF",
            "TEAM",
            "GUIDED",
            "ASSIGNED",
            "ORGANIZATION",
            "PROVINCE",
            "EVENT"
    );
    /** 角色编码正则：2～16 位，大写字母开头，其余为大写字母/数字/下划线（与 RoleCreateRequest 的 @Pattern 一致）。 */
    private static final String ROLE_CODE_REGEX = "^[A-Z][A-Z0-9_]{1,15}$";
    /** 角色名称最大长度（与 RoleCreateRequest/RoleUpdateRequest 的 @Size 上限一致）。 */
    private static final int ROLE_NAME_MAX_LENGTH = 32;
    /** 幂等结果保留时长：24 小时。 */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);

    /** 幂等操作名：创建角色。 */
    private static final String OP_CREATE = "RBAC_ROLE_CREATE";
    /** 幂等操作名：修改角色。 */
    private static final String OP_UPDATE = "RBAC_ROLE_UPDATE";
    /** 幂等操作名：角色授权（替换权限）。 */
    private static final String OP_AUTHORIZE = "RBAC_ROLE_AUTHORIZE";

    /** sys_menu.status 中「启用」的取值。 */
    private static final String PERMISSION_ENABLED = "1";

    /** 角色表 Mapper。 */
    private final SysRoleMapper roleMapper;
    /** 角色-菜单关联表 Mapper：负责授权关系的查询与重建。 */
    private final SysRoleMenuMapper roleMenuMapper;
    /** 用户-角色关联表 Mapper：用于查出某角色下的全部用户，以便撤销会话。 */
    private final SysUserRoleMapper userRoleMapper;
    /** 菜单/权限资源表 Mapper：校验待授权菜单是否存在且启用。 */
    private final SysMenuMapper menuMapper;
    /** 权限资源服务：EP-077 返回全量权限资源树供前端勾选。 */
    private final PermissionResourceService permissionResourceService;
    /** 幂等服务：包装三个写操作，保证同一 Key 重放只生效一次。 */
    private final IdempotencyService idempotencyService;
    /** 公共副作用服务：写 RBAC 审计、事务提交后撤销用户会话。 */
    private final RbacSideEffectService sideEffectService;
    /** 当前登录用户提供者：取操作人 ID。 */
    private final CurrentUserProvider currentUserProvider;
    /** 编程式事务模板：替换角色权限时包住“更新版本 + 删旧关联 + 插新关联”。 */
    private final TransactionTemplate transactionTemplate;
    /** JSON 序列化器：把审计参数转成 JSON 字符串。 */
    private final ObjectMapper objectMapper;

    /**
     * EP-073 角色列表。
     *
     * <p>实现：按 id 升序查询 sys_role（MyBatis-Plus 逻辑删除自动过滤 deleted = 1），
     * 再逐个转换为 RoleVO 返回。</p>
     */
    @Override
    public List<RoleVO> listRoles() {
        // 查询全部未删除角色，按主键升序保证列表顺序稳定
        List<SysRoleDO> roles = roleMapper.selectList(
                Wrappers.<SysRoleDO>lambdaQuery()
                        .orderByAsc(SysRoleDO::getId)
        );
        // 把实体列表逐个映射为对外 VO 列表
        return roles.stream().map(RoleVO::from).toList();
    }

    /**
     * EP-074 创建角色。
     *
     * <p>实现步骤：① 归一化并校验三个字段 → ② 校验 Idempotency-Key → ③ 取当前操作人
     * → ④ 构造请求指纹 → ⑤ 交给幂等执行器，首次请求时回调 doCreateRole 真正写库。</p>
     */
    @Override
    public RoleVO createRole(RoleCreateRequest request, String idempotencyKey) {
        // ① 归一化并校验角色编码（空值安全：request 为 null 时按空串处理，由校验抛出 400）
        String roleCode = normalizeCode(request == null ? null : request.getRoleCode());
        // ① 归一化并校验角色名称（去首尾空白、1～32 位）
        String roleName = normalizeRoleName(request == null ? null : request.getRoleName());
        // ① 归一化并校验数据范围（去空白转大写，必须在 8 个枚举值内）
        String dataScope = normalizeDataScope(request == null ? null : request.getDataScope());
        // ② 校验幂等键：缺失、空白或超过 64 位直接返回 400 + 10001
        requireIdempotencyKey(idempotencyKey);
        // ③ 从安全上下文取当前操作人 ID（未登录会抛 401）
        Long operatorId = currentUserProvider.requireUserId();

        // ④ 请求指纹：把参与幂等判定的字段组成不可变 Map，用于区分“同 Key 同内容重放”与“同 Key 不同内容冲突”
        Map<String, Object> fingerprint = Map.of(
                "role_code", roleCode,
                "role_name", roleName,
                "data_scope", dataScope
        );
        // ⑤ 幂等执行：同一用户 + 同一操作 + 同一 Key + 同一指纹只执行一次 doCreateRole，重放直接返回缓存结果
        return idempotencyService.execute(
                scopeOf(operatorId), // 幂等作用域：按操作人用户隔离
                OP_CREATE, // 操作名
                idempotencyKey, // 幂等键
                fingerprint, // 请求指纹
                IDEMPOTENCY_TTL, // 结果缓存 24 小时
                RoleVO.class, // 期望返回类型
                () -> doCreateRole(roleCode, roleName, dataScope, operatorId) // 首次请求真正执行的写库回调
        );
    }

    /**
     * EP-075 修改角色。
     *
     * <p>实现步骤：① 入口参数校验（roleId、request、version）
     * → ② 归一化可选的 role_name / data_scope，并校验“至少提交一项”
     * → ③ 校验幂等键、取操作人 → ④ 构造指纹 → ⑤ 幂等执行 doUpdateRole。</p>
     */
    @Override
    public IdVersionVO updateRole(Long roleId, RoleUpdateRequest request, String idempotencyKey) {
        // ① 路径参数校验：角色 ID 不能为空
        if (roleId == null) {
            throw invalidParam("role_id 不能为空");
        }
        // ① 请求体校验：不能为空
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        // ① 版本号校验：必须存在且非负（DTO 已有 @NotNull/@Min，这里兜底内部调用）
        requireVersion(request.getVersion());
        // ② 局部更新：提交了 role_name 才归一化校验，未提交（null）保持 null 表示不改
        String roleName = request.getRoleName() == null ? null : normalizeRoleName(request.getRoleName());
        // ② 局部更新：提交了 data_scope 才归一化校验，未提交（null）保持 null 表示不改
        String dataScope = request.getDataScope() == null
                ? null
                : normalizeDataScope(request.getDataScope());
        // ② “至少提交一项”只能在这里校验：两个字段都为 null 时请求没有可修改的内容，返回 400
        if (roleName == null && dataScope == null) {
            throw invalidParam("role_name 与 data_scope 至少提交一项");
        }
        // ③ 校验幂等键与取当前操作人
        requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();

        // ④ 请求指纹：用有序 Map 记录本次修改涉及的全部入参，包含目标角色 ID 与 version
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("role_id", String.valueOf(roleId));
        fingerprint.put("role_name", roleName);
        fingerprint.put("data_scope", dataScope);
        fingerprint.put("version", request.getVersion());

        // ⑤ 幂等执行 doUpdateRole：仅首次请求真正更新数据库并撤销会话
        return idempotencyService.execute(
                scopeOf(operatorId),
                OP_UPDATE,
                idempotencyKey,
                fingerprint,
                IDEMPOTENCY_TTL,
                IdVersionVO.class,
                () -> doUpdateRole(roleId, roleName, dataScope, request.getVersion(), operatorId)
        );
    }

    /**
     * EP-077 查询角色权限。
     *
     * <p>实现：先确认角色存在，再返回「角色 ID + 角色版本 + 已授权 menuId 列表 + 全量权限资源树」，
     * 前端据此回显已勾选节点并展示可选项。</p>
     */
    @Override
    public RolePermissionVO getRolePermissions(Long roleId) {
        // 查询角色，不存在时抛 404（同时避免对不存在角色暴露空权限）
        SysRoleDO role = requireRole(roleId);
        // 组装角色权限视图：已授权的菜单 ID + 全量权限资源树 + 当前版本号
        return RolePermissionVO.of(
                role.getId(),
                role.getVersion(),
                grantedMenuIds(role.getId()),
                permissionResourceService.menuTree()
        );
    }

    /**
     * EP-078 替换角色权限。
     *
     * <p>实现步骤：① 入口参数与版本校验 → ② 把 menu_ids 归一化为去重的 Long 列表
     * → ③ 校验幂等键、取操作人 → ④ 构造指纹 → ⑤ 幂等执行 doReplaceRolePermissions。</p>
     */
    @Override
    public RoleVersionVO replaceRolePermissions(
            Long roleId,
            RolePermissionUpdateRequest request,
            String idempotencyKey
    ) {
        // ① 路径参数与请求体非空校验
        if (roleId == null) {
            throw invalidParam("role_id 不能为空");
        }
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        // ① 角色版本号校验（参与乐观锁）
        requireVersion(request.getVersion());
        // ② 归一化 menu_ids：拒绝 null、空元素、非数字，去重并保持提交顺序；空列表表示清空权限
        List<Long> menuIds = normalizeMenuIds(request.getMenuIds());
        // ③ 校验幂等键与取当前操作人
        requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();

        // ④ 请求指纹：menu_ids 先排序再转字符串，保证“同一集合不同顺序”被视为同一内容
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("role_id", String.valueOf(roleId));
        fingerprint.put("menu_ids", menuIds.stream().sorted().map(String::valueOf).toList());
        fingerprint.put("version", request.getVersion());

        // ⑤ 幂等执行 doReplaceRolePermissions
        return idempotencyService.execute(
                scopeOf(operatorId),
                OP_AUTHORIZE,
                idempotencyKey,
                fingerprint,
                IDEMPOTENCY_TTL,
                RoleVersionVO.class,
                () -> doReplaceRolePermissions(roleId, menuIds, request.getVersion(), operatorId)
        );
    }

    // ------------------------------------------------------------------
    // 写操作实现
    // ------------------------------------------------------------------

    /**
     * 创建角色的真正写库逻辑（仅在幂等首次请求时执行）。
     *
     * <p>实现：先查重 → 组装实体（审计字段、deleted=0、version=0）→ 插入，
     * 并发插入触发唯一索引冲突时转换为业务错误 40002 → 写 RBAC 审计 → 返回新建角色。</p>
     */
    private RoleVO doCreateRole(String roleCode, String roleName, String dataScope, Long operatorId) {
        // 前置查重：role_code 已存在直接返回重复错误（数据库唯一索引仍会在并发时兜底）
        if (existsRoleCode(roleCode)) {
            throw duplicateRoleCode();
        }

        // 组装待插入实体：只填业务字段与审计字段，id 由数据库自增
        SysRoleDO entity = new SysRoleDO();
        entity.setRoleCode(roleCode);
        entity.setRoleName(roleName);
        entity.setDataScope(dataScope);
        // 创建时间与更新时间在首次插入时相同
        LocalDateTime now = LocalDateTime.now();
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        // 创建人/更新人都是当前操作人
        entity.setCreatedBy(operatorId);
        entity.setUpdatedBy(operatorId);
        // 逻辑删除标记：0 = 未删除
        entity.setDeleted(0);
        // 乐观锁初始版本号：0
        entity.setVersion(0);
        try {
            // 插入角色记录（MyBatis-Plus 会将自增主键回填到 entity.id）
            roleMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            // 并发创建同编码角色时数据库唯一索引会抛 DuplicateKeyException，统一转成业务重复错误
            throw duplicateRoleCode();
        }

        // 写 RBAC 审计日志：记录角色 ID、编码、名称、数据范围（均为非敏感字段）
        sideEffectService.audit(
                operatorId,
                "ROLE_CREATE",
                params(Map.of(
                        "role_id", String.valueOf(entity.getId()),
                        "role_code", roleCode,
                        "role_name", roleName,
                        "data_scope", dataScope
                )),
                0 // 结果码 0 = 成功
        );
        // 返回新建角色的对外视图
        return RoleVO.from(entity);
    }

    /**
     * 修改角色的真正写库逻辑（仅在幂等首次请求时执行）。
     *
     * <p>实现：读取角色并做版本条件更新 → 影响行数不为 1 说明版本冲突（409）
     * → 写审计（before/after 快照）→ 若数据范围发生变化，撤销该角色下全部用户的旧会话。</p>
     */
    private IdVersionVO doUpdateRole(
            Long roleId,
            String roleName,
            String dataScope,
            Integer version,
            Long operatorId
    ) {
        // 读取角色当前状态：既用于校验存在，也用于计算“未提交字段保持原值”和审计 before 快照
        SysRoleDO existing = requireRole(roleId);
        // 未提交（null）的字段沿用库内原值，实现 PATCH 局部更新语义
        String effectiveName = roleName == null ? existing.getRoleName() : roleName;
        String effectiveScope = dataScope == null ? existing.getDataScope() : dataScope;
        // 记录修改前快照，写入审计的 before 部分
        Map<String, Object> before = roleSnapshot(existing);

        // 构造更新实体：只带主键、新值、审计字段和前端回传的 version
        SysRoleDO update = new SysRoleDO();
        update.setId(roleId);
        update.setRoleName(effectiveName);
        update.setDataScope(effectiveScope);
        update.setUpdatedAt(LocalDateTime.now());
        update.setUpdatedBy(operatorId);
        update.setVersion(version); // 作为 WHERE version = ? 条件，同时 SET version = version + 1
        // 执行乐观锁更新：影响行数 1 表示版本匹配且更新成功
        int rows = roleMapper.updateById(update);
        // 影响行数不是 1（通常是版本已被他人修改）→ 抛 409 业务冲突
        if (rows != 1) {
            throw versionConflict();
        }
        // 更新后的新版本号 = 旧版本 + 1
        Integer newVersion = version + 1;

        // 组装修改后快照，写入审计的 after 部分
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("role_id", String.valueOf(roleId));
        after.put("role_name", effectiveName);
        after.put("data_scope", effectiveScope);
        after.put("version", newVersion);

        // 写 RBAC 审计日志：同时记录 before 与 after，便于追溯谁把角色改成了什么
        sideEffectService.audit(
                operatorId,
                "ROLE_UPDATE",
                params(Map.of("before", before, "after", after)),
                0
        );

        // 判断数据范围是否真的发生变化：只有变化才需要让旧会话失效
        boolean scopeChanged = !Objects.equals(existing.getDataScope(), effectiveScope);
        if (scopeChanged) {
            // 数据范围变化会改变用户可见数据，必须撤销该角色下所有用户的旧会话
            sideEffectService.revokeSessionsOfUsers(userIdsOfRole(roleId), "ROLE_UPDATE");
        }
        // 返回角色 ID 与更新后的版本号
        return new IdVersionVO(String.valueOf(roleId), newVersion);
    }

    /**
     * 替换角色权限的真正写库逻辑（仅在幂等首次请求时执行）。
     *
     * <p>实现：确认角色存在并校验待授权菜单可用 → 记录授权前菜单列表
     * → 在 TransactionTemplate 事务内完成「乐观锁更新角色版本 + 删除旧 sys_role_menu + 逐条插入新关联」
     * → 写审计 → 撤销该角色下全部用户的旧会话。</p>
     */
    private RoleVersionVO doReplaceRolePermissions(
            Long roleId,
            List<Long> menuIds,
            Integer version,
            Long operatorId
    ) {
        // 确认角色存在（不存在直接 404，不进入事务）
        SysRoleDO role = requireRole(roleId);
        // 校验 menu_ids 中的每个菜单都存在且处于启用状态（空列表直接放行）
        ensureMenusUsable(menuIds);
        // 记录授权前的菜单 ID 列表，写入审计 before 部分
        List<String> before = grantedMenuIds(roleId);

        // 事务内完成“涨版本 + 重建关联”：三步必须原子，任一步失败整体回滚
        Long newVersion = transactionTemplate.execute(status -> {
            // 构造只带主键/审计字段/version 的更新实体
            SysRoleDO update = new SysRoleDO();
            update.setId(roleId);
            update.setUpdatedAt(LocalDateTime.now());
            update.setUpdatedBy(operatorId);
            update.setVersion(version); // WHERE version = ? 乐观锁条件
            // 更新角色记录：版本匹配则 version + 1
            int rows = roleMapper.updateById(update);
            // 版本不匹配（rows != 1）抛 409，事务回滚
            if (rows != 1) {
                throw versionConflict();
            }
            // 删除该角色现有的全部角色-菜单关联（物理删除关系表，关系表无 deleted 列）
            roleMenuMapper.delete(
                    Wrappers.<SysRoleMenuDO>lambdaQuery().eq(SysRoleMenuDO::getRoleId, roleId)
            );
            // 逐条插入新的角色-菜单关联（menuIds 已在入口去重）
            for (Long menuId : menuIds) {
                SysRoleMenuDO relation = new SysRoleMenuDO();
                relation.setRoleId(roleId);
                relation.setMenuId(menuId);
                roleMenuMapper.insert(relation);
            }
            // 返回新版本号，供事务外写审计与响应使用
            return (long) (version + 1);
        });

        // 防御性检查：事务回调正常一定返回非 null，这里兜底避免拆箱空指针
        if (newVersion == null) {
            throw new BizException(
                    ErrorCode.INTERNAL_ERROR.getCode(),
                    "角色授权事务未返回结果"
            );
        }

        // 写 RBAC 审计日志：记录授权前后的菜单 ID 集合与新版本号
        sideEffectService.audit(
                operatorId,
                "ROLE_AUTHORIZE",
                params(Map.of(
                        "role_id", String.valueOf(roleId),
                        "before_menu_ids", before,
                        "after_menu_ids", menuIds.stream().map(String::valueOf).toList(),
                        "version", newVersion
                )),
                0
        );

        // 角色权限变化后，拥有该角色的用户旧会话立即失效
        sideEffectService.revokeSessionsOfUsers(userIdsOfRole(roleId), "ROLE_AUTHORIZE");
        // 返回角色 ID 与新的角色版本号
        return new RoleVersionVO(String.valueOf(roleId), Math.toIntExact(newVersion));
    }

    // ------------------------------------------------------------------
    // 查询与校验
    // ------------------------------------------------------------------

    /**
     * 按 ID 查角色，不存在则抛 404。
     *
     * <p>注意：selectById 受 @TableLogic 影响会自动过滤 deleted = 1 的角色。</p>
     */
    private SysRoleDO requireRole(Long roleId) {
        // roleId 为 null 时不查库直接按不存在处理
        SysRoleDO role = roleId == null ? null : roleMapper.selectById(roleId);
        if (role == null) {
            // 统一返回“角色不存在或对当前用户不可见”，不区分具体原因
            throw new BizException(
                    ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                    "角色不存在或对当前用户不可见"
            );
        }
        return role;
    }

    /**
     * 查询某角色当前已授权的菜单 ID 列表（转为字符串，按查询顺序返回）。
     */
    private List<String> grantedMenuIds(Long roleId) {
        // 查 sys_role_menu 中该角色的全部关联，把 menuId 过滤空值后转成字符串列表
        return roleMenuMapper.selectList(
                        Wrappers.<SysRoleMenuDO>lambdaQuery().eq(SysRoleMenuDO::getRoleId, roleId)
                ).stream()
                .map(SysRoleMenuDO::getMenuId)
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .toList();
    }

    /**
     * 查询拥有该角色的全部用户 ID（去重），用于撤销会话。
     */
    private List<Long> userIdsOfRole(Long roleId) {
        // 查 sys_user_role 中该角色的所有关联，提取 userId 去重
        return userRoleMapper.selectList(
                        Wrappers.<SysUserRoleDO>lambdaQuery().eq(SysUserRoleDO::getRoleId, roleId)
                ).stream()
                .map(SysUserRoleDO::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    /**
     * 判断角色编码是否已被占用。
     *
     * <p>注意：这里的 selectCount 走 MyBatis-Plus 逻辑删除过滤（只统计 deleted = 0 的角色）。</p>
     */
    private boolean existsRoleCode(String roleCode) {
        // 统计同 role_code 且未删除的角色数量，大于 0 即视为已存在
        return roleMapper.selectCount(
                Wrappers.<SysRoleDO>lambdaQuery().eq(SysRoleDO::getRoleCode, roleCode)
        ) > 0;
    }

    /**
     * 校验待授权的菜单 ID 全部存在且全部为启用状态。
     *
     * <p>实现：空列表直接返回（清空权限是合法操作）；批量查询后数量不一致说明有不存在/已删除的 ID；
     * 任一菜单 status 不为 "1" 说明已停用，不允许再授权。</p>
     */
    private void ensureMenusUsable(List<Long> menuIds) {
        // 空列表表示清空该角色权限，无需校验
        if (menuIds.isEmpty()) {
            return;
        }
        // 批量按主键查询菜单（逻辑删除的菜单查不出来）
        List<SysMenuDO> menus = menuMapper.selectBatchIds(menuIds);
        // 查出的数量与请求数量不一致 → 说明请求里包含不存在或已删除的菜单 ID
        if (menus.size() != menuIds.size()) {
            throw invalidParam("menu_ids 包含不存在的权限资源");
        }
        // 任一菜单处于停用状态（status != 1）都不允许授权
        boolean disabled = menus.stream()
                .anyMatch(menu -> !PERMISSION_ENABLED.equals(String.valueOf(menu.getStatus())));
        if (disabled) {
            throw invalidParam("menu_ids 包含已停用的权限资源");
        }
    }

    /**
     * 把字符串形式的 menu_ids 归一化为去重的 Long 列表。
     *
     * <p>实现：null 直接报错（缺字段）；逐个 trim 后转 Long，空值或非数字返回 400；
     * 使用 LinkedHashSet 去重并保留首次出现顺序。</p>
     */
    private List<Long> normalizeMenuIds(List<String> menuIds) {
        // 幂等/内部调用兜底：menu_ids 缺失直接 400
        if (menuIds == null) {
            throw invalidParam("menu_ids 不能为空");
        }
        // 去重容器：按提交顺序保序
        Set<Long> ids = new LinkedHashSet<>();
        for (String raw : menuIds) {
            // 不允许 null 或空白元素
            if (raw == null || raw.isBlank()) {
                throw invalidParam("menu_ids 不能包含空值");
            }
            try {
                // trim 后转数字 ID，加入去重集合
                ids.add(Long.valueOf(raw.trim()));
            } catch (NumberFormatException e) {
                // 非数字字符串一律视为参数错误
                throw invalidParam("menu_ids 必须是数字 ID");
            }
        }
        // 转成 ArrayList 返回，保留顺序
        return new ArrayList<>(ids);
    }

    /**
     * 校验并归一化角色编码：去首尾空白后必须匹配大写编码正则。
     */
    private String normalizeCode(String roleCode) {
        // null 按空串处理，统一走正则校验
        String value = roleCode == null ? "" : roleCode.trim();
        // 不匹配正则（长度、首字母、字符集）直接 400
        if (!value.matches(ROLE_CODE_REGEX)) {
            throw invalidParam("role_code 必须为 2-16 位大写字母、数字或下划线，且以字母开头");
        }
        return value;
    }

    /**
     * 校验并归一化角色名称：去首尾空白后长度必须在 1～32 之间。
     */
    private String normalizeRoleName(String roleName) {
        // null 按空串处理，统一走长度校验
        String value = roleName == null ? "" : roleName.trim();
        // 去空白后为空或超过 32 位都拒绝
        if (value.isEmpty() || value.length() > ROLE_NAME_MAX_LENGTH) {
            throw invalidParam("role_name 长度必须为 1-32");
        }
        return value;
    }

    /**
     * 校验并归一化数据范围：去空白转大写后必须在 DATA_SCOPES 枚举集合内。
     *
     * <p>这里就是「DTO 只做 @NotBlank、枚举留给 Service」的那一层校验；支持小写输入归一化为大写。</p>
     */
    private String normalizeDataScope(String dataScope) {
        // 去空白并统一转大写（Locale.ROOT 避免与系统语言相关的转换差异）
        String value = dataScope == null ? "" : dataScope.trim().toUpperCase(Locale.ROOT);
        // 不在枚举集合内则返回 400，并列出全部合法值
        if (!DATA_SCOPES.contains(value)) {
            throw invalidParam(
                    "data_scope 只能是 ALL、SELF、TEAM、GUIDED、ASSIGNED、ORGANIZATION、PROVINCE、EVENT"
            );
        }
        return value;
    }

    /**
     * 校验乐观锁版本号：必须存在且非负。
     */
    private void requireVersion(Integer version) {
        // null 或负数都不合法
        if (version == null || version < 0) {
            throw invalidParam("version 必须为非负整数");
        }
    }

    /**
     * 校验幂等键：必须存在、非空白且长度不超过 64。
     */
    private void requireIdempotencyKey(String idempotencyKey) {
        // 缺失、空串、纯空白或超过 64 位 → 统一 400 + 10001
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
    }

    /**
     * 构造幂等作用域：以当前操作人用户为粒度隔离幂等键，避免不同用户使用相同 Key 互相影响。
     */
    private IdempotencyScope scopeOf(Long operatorId) {
        // PrincipalType.USER 表示按用户隔离，principalId 为用户 ID 字符串
        return new IdempotencyScope(IdempotencyScope.PrincipalType.USER, String.valueOf(operatorId));
    }

    /**
     * 构造角色快照 Map，用于审计日志的 before 部分。
     */
    private Map<String, Object> roleSnapshot(SysRoleDO role) {
        // 使用有序 Map 保证审计 JSON 字段顺序稳定
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("role_id", role.getId() == null ? null : String.valueOf(role.getId()));
        snapshot.put("role_code", role.getRoleCode());
        snapshot.put("role_name", role.getRoleName());
        snapshot.put("data_scope", role.getDataScope());
        snapshot.put("version", role.getVersion());
        return snapshot;
    }

    /**
     * 把审计参数对象序列化为 JSON 字符串；序列化失败时降级为 "{}" 并记录告警，不影响业务结果。
     */
    private String params(Object value) {
        try {
            // 使用 Jackson 序列化为 JSON
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            // 序列化失败不应阻断业务，返回空 JSON 并打告警
            log.warn("审计参数序列化失败: {}", e.getClass().getSimpleName());
            return "{}";
        }
    }

    /** 构造「角色编码已存在」业务异常（错误码 DUPLICATE_RELATION，HTTP 409）。 */
    private BizException duplicateRoleCode() {
        return new BizException(ErrorCode.DUPLICATE_RELATION.getCode(), "角色编码已存在");
    }

    /** 构造「乐观锁版本冲突」业务异常（错误码 BUSINESS_CONFLICT，HTTP 409）。 */
    private BizException versionConflict() {
        return new BizException(
                ErrorCode.BUSINESS_CONFLICT.getCode(),
                "数据已被他人修改，请刷新后重试"
        );
    }

    /** 构造「参数非法」业务异常（错误码 INVALID_PARAM，HTTP 400）。 */
    private BizException invalidParam(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }
}