package com.campus.contest.module.organization.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.organization.dto.RoleAssignmentCreateRequest;
import com.campus.contest.module.organization.dto.RoleAssignmentUpdateRequest;
import com.campus.contest.module.organization.entity.ContestEditionScopeDO;
import com.campus.contest.module.organization.entity.OrganizationDO;
import com.campus.contest.module.organization.mapper.ContestEditionScopeMapper;
import com.campus.contest.module.organization.mapper.OrganizationMapper;
import com.campus.contest.module.organization.mapper.RoleAssignmentMapper;
import com.campus.contest.module.organization.model.EffectiveGrant;
import com.campus.contest.module.organization.model.ScopeType;
import com.campus.contest.module.organization.service.OrganizationScopeService;
import com.campus.contest.module.organization.service.RoleAssignmentService;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.entity.SysRoleDO;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.entity.SysUserRoleDO;
import com.campus.contest.module.system.mapper.SysRoleMapper;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.system.service.AuditLogService;
import com.campus.contest.module.system.service.DictionaryQueryService;
import com.campus.contest.module.system.service.RbacSideEffectService;
import com.campus.contest.module.system.vo.IdVersionVO;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 范围角色授权服务（EP-090/EP-091）：把“某用户在某范围内拥有某角色”安全地授予、调整或停用。
 *
 * <p><b>为什么不能只改 sys_user_role：</b>管理员角色一旦授错，可能看到其它学校/省份的数据，
 * 因此本服务写入前连续过四关：</p>
 * <ol>
 *   <li><b>角色白名单：</b>永不通过本接口授予全局 ADMIN；只开放五种范围角色，且角色必须与范围匹配
 *       （学校管理员→学校组织、省级管理员→省份、国家级管理员→国家级主办方、赛事经理/评委→具体范围）；</li>
 *   <li><b>目标真实有效：</b>目标用户存在且启用；组织/省份/赛事存在并可用；新授权不能落到
 *       已归档赛事或已停用主办组织；</li>
 *   <li><b>防同级/越级委托：</b>只有 GLOBAL ADMIN 可任意授受范围管理员；其他管理者只能向下委托
 *       EVENT_MANAGER 或 REVIEWER，且目标必须被自己的有效范围覆盖；</li>
 *   <li><b>可撤销旧范围：</b>停用既有授权时不再要求目标仍“可用于新授权”，组织后来停用、赛事后来归档
 *       或主办方停用都不妨碍把旧授权关掉，避免权限无法回收。</li>
 * </ol>
 *
 * <p><b>一致性与即时生效：</b>授权写入、before/after 审计在同一个数据库事务；version 做真实乐观锁，
 * 数据库唯一键防重复授权。事务提交后才调用 {@link RbacSideEffectService} 撤销目标用户全部旧会话，
 * 让旧 JWT 中的权限快照立即失效；撤销失败会返回 503，不能向调用方报告“完全成功”。
 * 幂等键及请求指纹保留 24 小时，防重复提交重复写授权。</p>
 */
@Service
@RequiredArgsConstructor
public class RoleAssignmentServiceImpl implements RoleAssignmentService {

    /** 角色编码常量；ADMIN 只作为判断全局管理者的依据，绝不由本服务授予。 */
    private static final String ROLE_ADMIN = "ADMIN";
    private static final String ROLE_SCHOOL_ADMIN = "SCHOOL_ADMIN";
    private static final String ROLE_PROVINCE_ADMIN = "PROVINCE_ADMIN";
    private static final String ROLE_NATIONAL_ADMIN = "NATIONAL_ADMIN";
    private static final String ROLE_EVENT_MANAGER = "EVENT_MANAGER";
    private static final String ROLE_REVIEWER = "REVIEWER";

    /** 组织类型与省份字典编码。 */
    private static final String ORG_SCHOOL = "SCHOOL";
    private static final String ORG_NATIONAL = "NATIONAL_ORGANIZER";
    private static final String PROVINCE_DICTIONARY = "CN_PROVINCE";

    /** 常见状态值：用户启用、授权启用/停用、逻辑未删、组织启用、赛事已归档。 */
    private static final int USER_ACTIVE = 1;
    private static final int GRANT_ACTIVE = 1;
    private static final int GRANT_INACTIVE = 0;
    private static final int NOT_DELETED = 0;
    private static final int ORGANIZATION_ACTIVE = 1;
    private static final int EVENT_ARCHIVED = 5;
    /** 幂等成功结果保留 24 小时。 */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);

    /** 审计动作名。 */
    private static final String OP_CREATE = "ROLE_ASSIGNMENT_CREATE";
    private static final String OP_UPDATE = "ROLE_ASSIGNMENT_UPDATE";

    /** 本接口支持授予的范围角色（不包含 ADMIN）。 */
    private static final Set<String> SUPPORTED_ROLES = Set.of(
            ROLE_SCHOOL_ADMIN,
            ROLE_PROVINCE_ADMIN,
            ROLE_NATIONAL_ADMIN,
            ROLE_EVENT_MANAGER,
            ROLE_REVIEWER
    );
    /** 非全局管理者可向下委托的角色只有赛事经理和评委。 */
    private static final Set<String> DELEGABLE_ROLES = Set.of(
            ROLE_EVENT_MANAGER,
            ROLE_REVIEWER
    );

    /** 授权表 Mapper；负责查重、插入、带版本更新。 */
    private final RoleAssignmentMapper roleAssignmentMapper;
    /** 按 role_code 查角色主档取得 role_id。 */
    private final SysRoleMapper roleMapper;
    /** 目标用户是否存在/启用。 */
    private final SysUserMapper userMapper;
    /** 范围类型 ORGANIZATION 时查目标组织及其类型/状态。 */
    private final OrganizationMapper organizationMapper;
    /** 范围类型 EVENT 时查赛事及主办组织/省份。 */
    private final ContestEditionScopeMapper contestEditionMapper;
    /** 省份有效性走 CN_PROVINCE 字典快照。 */
    private final DictionaryQueryService dictionaryQueryService;
    /** 操作人有效授权集合，用于判断管理范围覆盖关系。 */
    private final OrganizationScopeService organizationScopeService;
    /** 幂等执行器。 */
    private final IdempotencyService idempotencyService;
    /** 系统审计服务，与业务写同事务。 */
    private final AuditLogService auditLogService;
    /** 统一 RBAC 副作用：提交后撤销目标用户旧会话。 */
    private final RbacSideEffectService sideEffectService;
    /** 当前操作人 ID。 */
    private final CurrentUserProvider currentUserProvider;
    /** 编程式事务模板。 */
    private final TransactionTemplate transactionTemplate;
    /** 审计参数 JSON 序列化。 */
    private final ObjectMapper objectMapper;

    /**
     * 新建范围角色授权（幂等，必须带 Idempotency-Key）。
     * 先校验请求结构、ID、范围类型和有效期，再以操作人 + 参数指纹调用幂等服务；
     * 角色/目标/委托权限/唯一性/落库/审计在事务核心中完成，提交后才撤销目标用户会话。
     */
    @Override
    public IdVersionVO createAssignment(
            RoleAssignmentCreateRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        Long targetUserId = parseId(request.getUserId(), "user_id");
        String roleCode = normalizeRoleCode(request.getRoleCode());
        ScopeType scopeType = parseScopeType(request.getScopeType());
        Long scopeId = parseId(request.getScopeId(), "scope_id");
        validateCreateTimes(request.getValidFrom(), request.getValidTo());
        String key = requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();

        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("user_id", String.valueOf(targetUserId));
        fingerprint.put("role_code", roleCode);
        fingerprint.put("scope_type", scopeType.name());
        fingerprint.put("scope_id", String.valueOf(scopeId));
        fingerprint.put("valid_from", request.getValidFrom());
        fingerprint.put("valid_to", request.getValidTo());

        return idempotencyService.execute(
                scopeOf(operatorId),
                OP_CREATE,
                key,
                fingerprint,
                IDEMPOTENCY_TTL,
                IdVersionVO.class,
                () -> doCreateAssignment(
                        targetUserId,
                        roleCode,
                        scopeType,
                        scopeId,
                        request.getValidFrom(),
                        request.getValidTo(),
                        operatorId
                )
        );
    }

    /**
     * 修改已有范围授权的范围、启用状态或截止时间（EP-091）；幂等键可选，version 必填。
     * 可局部更新，但修改范围时 scope_type 和 scope_id 必须成对提交；不能修改被授权用户和角色本身。
     */
    @Override
    public IdVersionVO updateAssignment(
            Long assignmentId,
            RoleAssignmentUpdateRequest request,
            String idempotencyKey
    ) {
        if (assignmentId == null) {
            throw invalidParam("assignment_id 不能为空");
        }
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        if (request.getVersion() == null || request.getVersion() < 0) {
            throw invalidParam("version 必须为非负整数");
        }
        if (!request.hasScope() && request.getActive() == null && !request.hasValidTo()) {
            throw invalidParam("scope_type、scope_id、active、valid_to 至少提交一项");
        }
        if (request.hasScope()
                && (!StringUtils.hasText(request.getScopeType())
                || !StringUtils.hasText(request.getScopeId()))) {
            throw invalidParam("修改范围时 scope_type 和 scope_id 必须同时提交");
        }
        String key = optionalIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();

        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("assignment_id", String.valueOf(assignmentId));
        fingerprint.put("scope_present", request.hasScope());
        fingerprint.put("scope_type", request.hasScope() ? request.getScopeType() : null);
        fingerprint.put("scope_id", request.hasScope() ? request.getScopeId() : null);
        fingerprint.put("active", request.getActive());
        fingerprint.put("valid_to_present", request.hasValidTo());
        fingerprint.put("valid_to", request.hasValidTo() ? request.getValidTo() : null);
        fingerprint.put("version", request.getVersion());

        if (key == null) {
            return doUpdateAssignment(assignmentId, request, operatorId);
        }
        return idempotencyService.execute(
                scopeOf(operatorId),
                OP_UPDATE,
                key,
                fingerprint,
                IDEMPOTENCY_TTL,
                IdVersionVO.class,
                () -> doUpdateAssignment(assignmentId, request, operatorId)
        );
    }

    /**
     * 新建授权事务核心：目标用户启用 → 角色存在且非 ADMIN → 解析并校验新目标可用 →
     * 校验调用人是否有权在该目标上授该角色 → 查重并插入启用授权（初始 version=0）→ 写 after 审计。
     * 事务返回 targetUserId 后，外层立即撤销该用户旧会话；撤销失败不会对外报完全成功。
     */
    private IdVersionVO doCreateAssignment(
            Long targetUserId,
            String roleCode,
            ScopeType scopeType,
            Long scopeId,
            LocalDateTime validFrom,
            LocalDateTime validTo,
            Long operatorId
    ) {
        long startedAt = System.currentTimeMillis();
        AssignmentMutation mutation = transactionTemplate.execute(status -> {
            requireUser(targetUserId, true);
            SysRoleDO role = requireAssignableRole(roleCode);
            ScopeTarget target = resolveAssignableTarget(roleCode, scopeType, scopeId);
            authorizeAssignment(operatorId, roleCode, target);

            // 应用层预查给出友好错误；数据库唯一键在并发下兜底，重复都映射为 DUPLICATE_RELATION。
            long duplicates = roleAssignmentMapper.selectCount(
                    Wrappers.<SysUserRoleDO>lambdaQuery()
                            .eq(SysUserRoleDO::getUserId, targetUserId)
                            .eq(SysUserRoleDO::getRoleId, role.getId())
                            .eq(SysUserRoleDO::getScopeType, scopeType.name())
                            .eq(SysUserRoleDO::getScopeId, scopeId)
            );
            if (duplicates > 0) {
                throw duplicateAssignment();
            }

            SysUserRoleDO entity = new SysUserRoleDO();
            entity.setUserId(targetUserId);
            entity.setRoleId(role.getId());
            entity.setScopeType(scopeType.name());
            entity.setScopeId(scopeId);
            entity.setStatus(GRANT_ACTIVE);
            entity.setValidFrom(validFrom);
            entity.setValidTo(validTo);
            entity.setUpdatedAt(LocalDateTime.now());
            entity.setUpdatedBy(operatorId);
            entity.setDeleted(0);
            entity.setVersion(0);
            try {
                roleAssignmentMapper.insert(entity);
            } catch (DuplicateKeyException e) {
                throw duplicateAssignment();
            }

            IdVersionVO response = new IdVersionVO(
                    String.valueOf(entity.getId()),
                    entity.getVersion()
            );
            recordAudit(
                    operatorId,
                    OP_CREATE,
                    Map.of("after", assignmentSnapshot(entity, roleCode)),
                    startedAt
            );
            return new AssignmentMutation(response, targetUserId);
        });
        if (mutation == null) {
            throw internalError("范围授权创建事务未返回结果");
        }
        // 必须等数据库事务提交后再动 Redis；Redis 失败不能回滚已提交数据库，但必须让请求感知失败。
        sideEffectService.revokeSessionsOfUsers(
                List.of(mutation.targetUserId()),
                OP_CREATE
        );
        return mutation.response();
    }

    /**
     * 修改授权的事务核心，最微妙的是“旧范围可撤销、新范围可授予”两套目标校验。
     *
     * <p>先验证旧授权存在且非 GLOBAL/0、version 匹配；对旧目标用 resolveExistingTarget +
     * authorizeExistingAssignment，即使组织停用/赛事归档也允许识别并停用回收。
     * 若范围变化或仍要启用，则对新目标用更严格的 resolveAssignableTarget（必须有效可用）并重新
     * 校验委托权；范围变化还要排除与其它记录重复。最后带 version 条件更新，写 before/after
     * 审计，提交后撤销目标用户旧会话。</p>
     */
    private IdVersionVO doUpdateAssignment(
            Long assignmentId,
            RoleAssignmentUpdateRequest request,
            Long operatorId
    ) {
        long startedAt = System.currentTimeMillis();
        AssignmentMutation mutation = transactionTemplate.execute(status -> {
            SysUserRoleDO existing = requireScopedAssignment(assignmentId);
            if (!Objects.equals(existing.getVersion(), request.getVersion())) {
                throw versionConflict();
            }

            ScopeType oldScopeType = ScopeType.from(existing.getScopeType())
                    .orElseThrow(() -> invalidParam("现有授权范围类型非法"));
            Long oldScopeId = existing.getScopeId();
            ScopeType newScopeType = request.hasScope()
                    ? parseScopeType(request.getScopeType())
                    : oldScopeType;
            Long newScopeId = request.hasScope()
                    ? parseId(request.getScopeId(), "scope_id")
                    : oldScopeId;
            boolean newActive = request.getActive() == null
                    ? Objects.equals(GRANT_ACTIVE, existing.getStatus())
                    : request.getActive();
            LocalDateTime newValidTo = request.hasValidTo()
                    ? request.getValidTo()
                    : existing.getValidTo();
            requireUser(existing.getUserId(), newActive);

            SysRoleDO role = roleMapper.selectById(existing.getRoleId());
            if (role == null) {
                throw notFound("授权角色不存在");
            }
            String roleCode = normalizeRoleCode(role.getRoleCode());
            requireSupportedRoleCode(roleCode);

            // 回收检查：即使目标组织/赛事后来失效，也允许识别旧授权并把它停用。
            ScopeTarget oldTarget = resolveExistingTarget(roleCode, oldScopeType, oldScopeId);
            authorizeExistingAssignment(operatorId, roleCode, oldTarget);
            boolean scopeChanged = !oldScopeType.equals(newScopeType)
                    || !oldScopeId.equals(newScopeId);
            // 只有“换范围”或“仍启用”才要求新目标当前有效；单纯停用旧范围不要求。
            boolean requiresAssignableTarget = scopeChanged || newActive;
            ScopeTarget newTarget = requiresAssignableTarget
                    ? resolveAssignableTarget(roleCode, newScopeType, newScopeId)
                    : oldTarget;
            if (scopeChanged) {
                authorizeAssignment(operatorId, roleCode, newTarget);
            }
            validateUpdateTime(existing.getValidFrom(), newValidTo, newActive);

            if (scopeChanged) {
                long duplicates = roleAssignmentMapper.selectCount(
                        Wrappers.<SysUserRoleDO>lambdaQuery()
                                .eq(SysUserRoleDO::getUserId, existing.getUserId())
                                .eq(SysUserRoleDO::getRoleId, existing.getRoleId())
                                .eq(SysUserRoleDO::getScopeType, newScopeType.name())
                                .eq(SysUserRoleDO::getScopeId, newScopeId)
                                .ne(SysUserRoleDO::getId, assignmentId)
                );
                if (duplicates > 0) {
                    throw duplicateAssignment();
                }
            }

            int newStatus = newActive ? GRANT_ACTIVE : GRANT_INACTIVE;
            try {
                int rows = roleAssignmentMapper.updateScopedAssignment(
                        assignmentId,
                        newScopeType.name(),
                        newScopeId,
                        newStatus,
                        newValidTo,
                        request.getVersion(),
                        operatorId
                );
                if (rows != 1) {
                    throw versionConflict();
                }
            } catch (DuplicateKeyException e) {
                throw duplicateAssignment();
            }

            int newVersion = request.getVersion() + 1;
            Map<String, Object> before = assignmentSnapshot(existing, roleCode);
            Map<String, Object> after = assignmentSnapshot(existing, roleCode);
            after.put("scope_type", newScopeType.name());
            after.put("scope_id", newScopeId);
            after.put("status", newStatus);
            after.put("valid_to", newValidTo);
            after.put("version", newVersion);
            recordAudit(
                    operatorId,
                    OP_UPDATE,
                    Map.of("before", before, "after", after),
                    startedAt
            );
            return new AssignmentMutation(
                    new IdVersionVO(String.valueOf(assignmentId), newVersion),
                    existing.getUserId()
            );
        });
        if (mutation == null) {
            throw internalError("范围授权修改事务未返回结果");
        }
        // 范围/启用状态/有效期变化后，旧令牌里的权限快照可能仍带旧权限，提交后统一撤销。
        sideEffectService.revokeSessionsOfUsers(
                List.of(mutation.targetUserId()),
                OP_UPDATE
        );
        return mutation.response();
    }

    /** 新授权委托权检查：读取操作人当前有效授权并交给统一的覆盖算法判断。 */
    private void authorizeAssignment(
            Long operatorId,
            String roleCode,
            ScopeTarget target
    ) {
        List<EffectiveGrant> grants = organizationScopeService.loadEffectiveGrants(operatorId);
        authorizeAgainstGrants(roleCode, target, grants);
    }

    /** 既有授权回收权检查：即使目标组织等已停用，也加载操作人对既有目标的管理授权。 */
    private void authorizeExistingAssignment(
            Long operatorId,
            String roleCode,
            ScopeTarget target
    ) {
        List<EffectiveGrant> grants =
                organizationScopeService.loadEffectiveGrantsForExistingTargets(operatorId);
        authorizeAgainstGrants(roleCode, target, grants);
    }

    /**
     * 范围委托的核心授权算法：有 GLOBAL ADMIN → 放行；否则只可委托 EVENT_MANAGER/REVIEWER，
     * 且操作人至少有一项有效授权覆盖目标（同组织且组织类型匹配 / 同省份且为省管理员 /
     * 同赛事主办组织或赛事所在省份）。学校管理员不能授省级/国家级管理员，也不能造出 ADMIN。
     */
    private void authorizeAgainstGrants(
            String roleCode,
            ScopeTarget target,
            List<EffectiveGrant> grants
    ) {
        boolean global = grants.stream()
                .anyMatch(grant -> ROLE_ADMIN.equals(grant.roleCode())
                        && grant.scopeType() == ScopeType.GLOBAL);
        if (global) {
            return;
        }
        if (!DELEGABLE_ROLES.contains(roleCode)) {
            throw dataForbidden("不能在当前范围内授予该管理员角色");
        }
        boolean allowed = grants.stream().anyMatch(grant ->
                managerGrantCoversTarget(grant, target)
        );
        if (!allowed) {
            throw dataForbidden("目标范围不在调用人的管理范围内");
        }
    }

    /**
     * 判断单条操作人授权是否覆盖目标：组织范围要求 scopeId 相同且管理员类型与目标组织类型匹配；
     * 省份范围只认 PROVINCE_ADMIN 同省；赛事范围可由主办组织对应的管理员或赛事所属省份的
     * 省级管理员管理。GLOBAL 已在调用方单独放行，不在这里匹配。
     */
    private boolean managerGrantCoversTarget(EffectiveGrant grant, ScopeTarget target) {
        String roleCode = normalizeNullableCode(grant.roleCode());
        if (roleCode == null || grant.scopeType() == null || grant.scopeId() == null) {
            return false;
        }
        if (target.type() == ScopeType.ORGANIZATION) {
            return grant.scopeType() == ScopeType.ORGANIZATION
                    && grant.scopeId().equals(target.scopeId())
                    && managesOrganizationType(roleCode, target.organization());
        }
        if (target.type() == ScopeType.PROVINCE) {
            return ROLE_PROVINCE_ADMIN.equals(roleCode)
                    && grant.scopeType() == ScopeType.PROVINCE
                    && grant.scopeId().equals(target.scopeId());
        }
        if (target.type() != ScopeType.EVENT) {
            return false;
        }
        ContestEditionScopeDO event = target.event();
        if (event == null) {
            return false;
        }
        if (grant.scopeType() == ScopeType.ORGANIZATION
                && event.getOwnerOrgId() != null
                && grant.scopeId().equals(event.getOwnerOrgId())) {
            return managesOrganizationType(roleCode, target.eventOwner());
        }
        if (grant.scopeType() == ScopeType.PROVINCE) {
            Long provinceCode = eventProvince(target);
            return ROLE_PROVINCE_ADMIN.equals(roleCode)
                    && provinceCode != null
                    && grant.scopeId().equals(provinceCode);
        }
        return false;
    }

    /** 组织范围的管理角色必须与组织类型配对：SCHOOL_ADMIN↔SCHOOL，NATIONAL_ADMIN↔NATIONAL_ORGANIZER。 */
    private boolean managesOrganizationType(String roleCode, OrganizationDO organization) {
        if (organization == null) {
            return false;
        }
        String orgType = normalizeNullableCode(organization.getOrgType());
        return (ROLE_SCHOOL_ADMIN.equals(roleCode) && ORG_SCHOOL.equals(orgType))
                || (ROLE_NATIONAL_ADMIN.equals(roleCode) && ORG_NATIONAL.equals(orgType));
    }

    /** 取赛事所属省份：优先赛事自身 province_code，缺失时回退主办组织省份；非数字返回 null。 */
    private Long eventProvince(ScopeTarget target) {
        ContestEditionScopeDO event = target.event();
        if (event != null && StringUtils.hasText(event.getProvinceCode())) {
            return parseLongOrNull(event.getProvinceCode());
        }
        OrganizationDO owner = target.eventOwner();
        return owner == null ? null : parseLongOrNull(owner.getProvinceCode());
    }

    /**
     * 解析“可以新授予/重新启用”的目标，校验比回收严格：禁止 GLOBAL；ORGANIZATION 必须是启用组织；
     * PROVINCE 必须是启用省份字典值；EVENT 必须存在、未归档（status != 5）且主办组织存在并启用；
     * 随后校验角色与范围类型兼容。
     */
    private ScopeTarget resolveAssignableTarget(
            String roleCode,
            ScopeType scopeType,
            Long scopeId
    ) {
        // 全局管理员只能通过受控基础 RBAC 流程分配，范围授权接口永远拒绝 GLOBAL。
        if (scopeType == ScopeType.GLOBAL) {
            throw dataForbidden("EP-090/EP-091 不能授予全局范围");
        }
        if (scopeId == null || scopeId <= 0) {
            throw invalidParam("scope_id 必须为正整数");
        }

        if (scopeType == ScopeType.ORGANIZATION) {
            OrganizationDO organization = organizationMapper.selectById(scopeId);
            if (organization == null
                    || !Objects.equals(ORGANIZATION_ACTIVE, organization.getStatus())) {
                throw notFound("目标组织不存在或不可用");
            }
            requireRoleScopeCompatibility(roleCode, scopeType, organization, null);
            return new ScopeTarget(scopeType, scopeId, organization, null, null);
        }

        if (scopeType == ScopeType.PROVINCE) {
            String provinceCode = String.valueOf(scopeId);
            if (!dictionaryQueryService.containsEnabledValue(
                    PROVINCE_DICTIONARY,
                    provinceCode
            )) {
                throw notFound("目标省份不存在或不可用");
            }
            requireRoleScopeCompatibility(roleCode, scopeType, null, null);
            return new ScopeTarget(scopeType, scopeId, null, null, null);
        }

        ContestEditionScopeDO event = contestEditionMapper.selectById(scopeId);
        if (event == null) {
            throw notFound("目标赛事不存在");
        }
        // 新授权/重新启用不允许指向已归档赛事；仅停用旧授权时走较宽松的 resolveExistingTarget。
        if (Objects.equals(EVENT_ARCHIVED, event.getStatus())) {
            throw stateConflict("已归档赛事不能新增或重新启用授权");
        }
        OrganizationDO owner = event.getOwnerOrgId() == null
                ? null
                : organizationMapper.selectById(event.getOwnerOrgId());
        if (owner == null
                || !Objects.equals(ORGANIZATION_ACTIVE, owner.getStatus())) {
            throw stateConflict("赛事主办组织不存在或已停用");
        }
        requireRoleScopeCompatibility(roleCode, scopeType, null, event);
        return new ScopeTarget(scopeType, scopeId, null, event, owner);
    }

    /**
     * 停用旧授权只要求原目标仍存在且角色/范围兼容。
     * 组织停用、赛事归档或主办组织停用不阻塞撤销。
     */
    private ScopeTarget resolveExistingTarget(
            String roleCode,
            ScopeType scopeType,
            Long scopeId
    ) {
        if (scopeType == ScopeType.GLOBAL) {
            throw invalidParam("GLOBAL 基础角色不由范围授权接口维护");
        }
        if (scopeId == null || scopeId <= 0) {
            throw invalidParam("现有 scope_id 非法");
        }

        if (scopeType == ScopeType.ORGANIZATION) {
            OrganizationDO organization = organizationMapper.selectById(scopeId);
            if (organization == null) {
                throw notFound("原授权组织不存在");
            }
            requireRoleScopeCompatibility(roleCode, scopeType, organization, null);
            return new ScopeTarget(scopeType, scopeId, organization, null, null);
        }

        if (scopeType == ScopeType.PROVINCE) {
            if (!dictionaryQueryService.containsEnabledValue(
                    PROVINCE_DICTIONARY,
                    String.valueOf(scopeId)
            )) {
                throw notFound("原授权省份不存在或不可用");
            }
            requireRoleScopeCompatibility(roleCode, scopeType, null, null);
            return new ScopeTarget(scopeType, scopeId, null, null, null);
        }

        ContestEditionScopeDO event = contestEditionMapper.selectById(scopeId);
        if (event == null) {
            throw notFound("原授权赛事不存在");
        }
        OrganizationDO owner = event.getOwnerOrgId() == null
                ? null
                : organizationMapper.selectById(event.getOwnerOrgId());
        requireRoleScopeCompatibility(roleCode, scopeType, null, event);
        return new ScopeTarget(scopeType, scopeId, null, event, owner);
    }

    /**
     * 角色 ↔ 范围类型兼容矩阵：SCHOOL_ADMIN 仅 ORGANIZATION 且组织类型 SCHOOL；
     * PROVINCE_ADMIN 仅 PROVINCE；NATIONAL_ADMIN 仅 NATIONAL_ORGANIZER 组织；
     * EVENT_MANAGER/REVIEWER 可绑定合法范围，其中 EVENT 必须带赛事实体。其它角色拒绝。
     */
    private void requireRoleScopeCompatibility(
            String roleCode,
            ScopeType scopeType,
            OrganizationDO organization,
            ContestEditionScopeDO event
    ) {
        switch (roleCode) {
            case ROLE_SCHOOL_ADMIN -> {
                if (scopeType != ScopeType.ORGANIZATION
                        || organization == null
                        || !ORG_SCHOOL.equals(normalizeNullableCode(organization.getOrgType()))) {
                    throw invalidParam("SCHOOL_ADMIN 只能绑定 SCHOOL 组织");
                }
            }
            case ROLE_PROVINCE_ADMIN -> {
                if (scopeType != ScopeType.PROVINCE) {
                    throw invalidParam("PROVINCE_ADMIN 只能绑定省份范围");
                }
            }
            case ROLE_NATIONAL_ADMIN -> {
                if (scopeType != ScopeType.ORGANIZATION
                        || organization == null
                        || !ORG_NATIONAL.equals(normalizeNullableCode(organization.getOrgType()))) {
                    throw invalidParam("NATIONAL_ADMIN 只能绑定国家级主办方组织");
                }
            }
            case ROLE_EVENT_MANAGER, ROLE_REVIEWER -> {
                if (scopeType == ScopeType.EVENT && event == null) {
                    throw invalidParam("赛事范围必须绑定有效赛事");
                }
            }
            default -> throw dataForbidden("当前角色不能通过范围授权接口授予");
        }
    }

    private SysRoleDO requireAssignableRole(String roleCode) {
        requireSupportedRoleCode(roleCode);
        SysRoleDO role = roleMapper.selectOne(
                Wrappers.<SysRoleDO>lambdaQuery().eq(SysRoleDO::getRoleCode, roleCode)
        );
        if (role == null) {
            throw invalidParam("role_code 不存在");
        }
        return role;
    }

    /** 永不授予全局 ADMIN；不在五种已开放范围角色内的编码也直接 DATA_FORBIDDEN。 */
    private void requireSupportedRoleCode(String roleCode) {
        if (ROLE_ADMIN.equals(roleCode) || !SUPPORTED_ROLES.contains(roleCode)) {
            throw dataForbidden("不能授予全局 ADMIN 或未开放的范围角色");
        }
    }

    /**
     * 读取本接口维护的范围授权行；不存在 404。GLOBAL 或 scopeId=0 的基础角色属于另一套
     * 用户角色管理（EP-007），这里拒绝修改，避免绕过基础 RBAC 的审计与会话撤销规则。
     */
    private SysUserRoleDO requireScopedAssignment(Long assignmentId) {
        SysUserRoleDO assignment = roleAssignmentMapper.selectById(assignmentId);
        if (assignment == null) {
            throw notFound("范围授权不存在");
        }
        ScopeType existingType = ScopeType.from(assignment.getScopeType())
                .orElseThrow(() -> invalidParam("现有授权范围类型非法"));
        if (existingType == ScopeType.GLOBAL
                || (assignment.getScopeId() != null && assignment.getScopeId() == 0L)) {
            throw invalidParam("GLOBAL/0 基础角色由 EP-007 维护");
        }
        return assignment;
    }

    /** 目标用户必须存在；新授予或保持启用时还须 status=1，单纯停用失效用户授权可放宽。 */
    private SysUserDO requireUser(Long userId, boolean requireActive) {
        SysUserDO user = userMapper.selectById(userId);
        if (user == null
                || (requireActive && !Objects.equals(USER_ACTIVE, user.getStatus()))) {
            throw notFound("目标用户不存在或不可用");
        }
        return user;
    }

    /** 新授权的 valid_to 若填写必须晚于当前时间，且 valid_to 必须严格晚于 valid_from。 */
    private void validateCreateTimes(LocalDateTime validFrom, LocalDateTime validTo) {
        LocalDateTime now = LocalDateTime.now();
        if (validTo != null && !validTo.isAfter(now)) {
            throw invalidParam("valid_to 必须晚于当前时间");
        }
        if (validFrom != null && validTo != null && !validTo.isAfter(validFrom)) {
            throw invalidParam("valid_to 必须晚于 valid_from");
        }
    }

    /** 修改后仍启用时 valid_to 必须未过期；任何时候 valid_to 都必须晚于 valid_from。 */
    private void validateUpdateTime(
            LocalDateTime validFrom,
            LocalDateTime validTo,
            boolean active
    ) {
        if (validTo == null) {
            return;
        }
        if (active && !validTo.isAfter(LocalDateTime.now())) {
            throw invalidParam("启用授权的 valid_to 必须晚于当前时间");
        }
        if (validFrom != null && !validTo.isAfter(validFrom)) {
            throw invalidParam("valid_to 必须晚于 valid_from");
        }
    }

    /** 生成审计快照，ID 用字符串、仅记录授权元数据，不包含令牌或敏感信息。 */
    private Map<String, Object> assignmentSnapshot(
            SysUserRoleDO assignment,
            String roleCode
    ) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("assignment_id", assignment.getId() == null
                ? null
                : String.valueOf(assignment.getId()));
        snapshot.put("user_id", assignment.getUserId() == null
                ? null
                : String.valueOf(assignment.getUserId()));
        snapshot.put("role_code", roleCode);
        snapshot.put("scope_type", assignment.getScopeType());
        snapshot.put("scope_id", assignment.getScopeId() == null
                ? null
                : String.valueOf(assignment.getScopeId()));
        snapshot.put("status", assignment.getStatus());
        snapshot.put("valid_from", assignment.getValidFrom());
        snapshot.put("valid_to", assignment.getValidTo());
        snapshot.put("version", assignment.getVersion());
        return snapshot;
    }

    private void recordAudit(
            Long operatorId,
            String operation,
            Map<String, Object> params,
            long startedAt
    ) {
        HttpServletRequest request = currentRequest();
        auditLogService.record(new AuditLogCommand(
                operatorId,
                "ORGANIZATION",
                operation,
                request == null ? null : request.getRequestURI(),
                request == null ? null : request.getMethod(),
                params(params),
                request == null ? null : request.getRemoteAddr(),
                Math.toIntExact(System.currentTimeMillis() - startedAt),
                0,
                null
        ));
    }

    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }

    private String params(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw internalError("审计参数序列化失败");
        }
    }

    private ScopeType parseScopeType(String value) {
        return ScopeType.from(value)
                .orElseThrow(() -> invalidParam("scope_type 非法"));
    }

    private Long parseId(String value, String field) {
        if (!StringUtils.hasText(value)) {
            throw invalidParam(field + " 不能为空");
        }
        try {
            long parsed = Long.parseLong(value.trim());
            if (parsed <= 0) {
                throw invalidParam(field + " 必须为正整数");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw invalidParam(field + " 必须为数字 ID");
        }
    }

    private Long parseLongOrNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String normalizeRoleCode(String value) {
        String roleCode = normalizeNullableCode(value);
        if (roleCode == null) {
            throw invalidParam("role_code 不能为空");
        }
        return roleCode;
    }

    private String normalizeNullableCode(String value) {
        return StringUtils.hasText(value)
                ? value.trim().toUpperCase(Locale.ROOT)
                : null;
    }

    private String requireIdempotencyKey(String idempotencyKey) {
        if (!StringUtils.hasText(idempotencyKey)) {
            throw invalidParam("缺少 Idempotency-Key 请求头");
        }
        String key = idempotencyKey.trim();
        if (key.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
        return key;
    }

    private String optionalIdempotencyKey(String idempotencyKey) {
        if (!StringUtils.hasText(idempotencyKey)) {
            return null;
        }
        String key = idempotencyKey.trim();
        if (key.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
        return key;
    }

    private IdempotencyScope scopeOf(Long operatorId) {
        return new IdempotencyScope(
                IdempotencyScope.PrincipalType.USER,
                String.valueOf(operatorId)
        );
    }

    private BizException duplicateAssignment() {
        return new BizException(
                ErrorCode.DUPLICATE_RELATION.getCode(),
                "目标用户已存在相同角色和范围授权"
        );
    }

    private BizException versionConflict() {
        return new BizException(
                ErrorCode.BUSINESS_CONFLICT.getCode(),
                "范围授权已被他人修改，请刷新后重试"
        );
    }

    private BizException notFound(String message) {
        return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), message);
    }

    private BizException dataForbidden(String message) {
        return new BizException(ErrorCode.DATA_FORBIDDEN.getCode(), message);
    }

    private BizException invalidParam(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    private BizException internalError(String message) {
        return new BizException(ErrorCode.INTERNAL_ERROR.getCode(), message);
    }

    private BizException stateConflict(String message) {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), message);
    }

    private record AssignmentMutation(
            IdVersionVO response,
            Long targetUserId
    ) {
    }

    private record ScopeTarget(
            ScopeType type,
            Long scopeId,
            OrganizationDO organization,
            ContestEditionScopeDO event,
            OrganizationDO eventOwner
    ) {
    }
}
