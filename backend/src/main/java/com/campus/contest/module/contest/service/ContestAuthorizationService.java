package com.campus.contest.module.contest.service;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.enums.ContestLevel;
import com.campus.contest.module.organization.entity.OrganizationDO;
import com.campus.contest.module.organization.mapper.OrganizationMapper;
import com.campus.contest.module.organization.model.EffectiveScope;
import com.campus.contest.module.organization.service.OrganizationScopeService;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Set;

/**
 * 竞赛模块的数据范围适配器。
 *
 * 组织、省份和赛事授权统一来自 OrganizationScopeService；本类只补充管理按钮权限
 * 与普通用户已确认学校信息，不复制范围授权矩阵。
 */
@Service
@RequiredArgsConstructor
public class ContestAuthorizationService {

    /** 只要用户拥有其中任一权限，就按“管理者”去构造查询范围；具体接口仍由 @PreAuthorize 限制动作。 */
    private static final Set<String> MANAGER_PERMISSIONS = Set.of(
            "contest:create",
            "contest:update",
            "edition:create",
            "edition:update",
            "edition:publish",
            "edition:milestone:create",
            "edition:milestone:update"
    );

    /** 组织/省份/赛事范围的事实源服务，避免在竞赛模块另写一套授权矩阵。 */
    private final OrganizationScopeService organizationScopeService;
    /** 当前登录用户 ID 提供器。 */
    private final CurrentUserProvider currentUserProvider;
    /** 读取用户学校归属与学校认证状态。 */
    private final SysUserMapper userMapper;
    /** 校验学校仍为启用状态。 */
    private final OrganizationMapper organizationMapper;

    /** 判断当前认证用户是否拥有任一竞赛管理按钮权限；未登录或匿名用户返回 false。 */
    public boolean canManage() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return false;
        }
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(MANAGER_PERMISSIONS::contains);
    }

    /**
     * 构造本次查询/操作使用的访问条件。
     *
     * <p>管理范围直接从 EffectiveScope 复制；普通用户的学校/省份只有在其学校认证状态为
     * VERIFIED 且学校有效时才写入，避免未认证用户通过填学校获得可见权限。</p>
     */
    public ContestAccessCriteria currentAccessCriteria() {
        Long userId = currentUserProvider.requireUserId();
        EffectiveScope scope = organizationScopeService.loadRequired(userId);
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(canManage());
        criteria.setGlobal(scope.global());
        criteria.setOrganizationIds(new ArrayList<>(scope.organizationIds()));
        criteria.setProvinceCodes(new ArrayList<>(scope.provinceCodes()));
        criteria.setEventIds(new ArrayList<>(scope.eventIds()));

        SysUserDO user = userMapper.selectById(userId);
        if (user != null
                && "VERIFIED".equalsIgnoreCase(user.getSchoolVerificationStatus())
                && user.getSchoolId() != null) {
            OrganizationDO school = organizationMapper.selectById(user.getSchoolId());
            if (school != null && Integer.valueOf(1).equals(school.getStatus())) {
                criteria.setViewerSchoolId(school.getId());
                criteria.setViewerProvinceCode(normalizeProvince(school.getProvinceCode()));
            }
        }
        return criteria;
    }

    /** 获取当前用户的有效组织范围；没有用户上下文时由底层直接失败。 */
    public EffectiveScope currentScope() {
        return organizationScopeService.loadCurrentRequired();
    }

    /** 要求当前用户是全局平台管理员，用于竞赛系列这种全局资源的写操作。 */
    public void requirePlatformAdmin() {
        if (!currentScope().global()) {
            throw dataForbidden("只有平台管理员可以维护竞赛系列");
        }
    }

    /** 要求能够管理指定组织，委托公共组织范围服务完成判断。 */
    public void requireOrganizationManageable(Long organizationId) {
        organizationScopeService.requireOrganizationManageable(organizationId);
    }

    /** 要求能够管理指定省份。 */
    public void requireProvinceManageable(String provinceCode) {
        organizationScopeService.requireProvinceManageable(provinceCode);
    }

    /** 要求拥有指定届次的明确授权或匹配的上级范围。 */
    public void requireEventManageable(Long editionId) {
        organizationScopeService.requireEventManageable(editionId);
    }

    /**
     * 竞赛实例的管理边界。
     *
     * 校级赛事只接受直属学校 ORGANIZATION 授权或该赛事 EVENT 授权；
     * 不能因为省份管理员拥有同省范围就管理学校比赛。
     */
    /**
     * 要求能够管理具体届次。
     *
     * <p>优先级为全局管理员 → EVENT 授权 → 直属组织授权 → 省级比赛允许省范围匹配。
     * 对 SCHOOL/NATIONAL 不授予“同省即可管理”的权限，避免范围越权。</p>
     */
    public void requireContestEventManageable(ContestEditionDO edition) {
        EffectiveScope scope = currentScope();
        if (scope.global() || scope.eventIds().contains(edition.getId())) {
            return;
        }
        boolean directOwner = edition.getOwnerOrgId() != null
                && scope.organizationIds().contains(edition.getOwnerOrgId());
        ContestLevel level = ContestLevel.parse(edition.getLevel());
        boolean allowed = switch (level) {
            case SCHOOL, NATIONAL -> directOwner;
            case PROVINCE -> directOwner
                    || normalizeProvince(edition.getProvinceCode()) != null
                    && scope.provinceCodes().contains(normalizeProvince(edition.getProvinceCode()));
        };
        if (!allowed) {
            throw dataForbidden("无权管理该赛事");
        }
    }

    /**
     * 创建前检查目标级别与主办范围是否匹配。
     *
     * <p>省级比赛看省份范围，其他比赛看直属组织范围；全局管理员直接放行。</p>
     */
    public void requireCreateScope(
            ContestLevel level,
            Long ownerOrgId,
            String provinceCode
    ) {
        if (currentScope().global()) {
            return;
        }
        if (level == ContestLevel.PROVINCE) {
            requireProvinceManageable(provinceCode);
            return;
        }
        requireDirectOrganizationManageable(ownerOrgId);
    }

    /** 要求当前用户直接拥有目标组织，而不是仅凭上级范围推导。 */
    public void requireDirectOrganizationManageable(Long organizationId) {
        EffectiveScope scope = currentScope();
        if (!scope.global()
                && (organizationId == null || !scope.organizationIds().contains(organizationId))) {
            throw dataForbidden("无权管理该组织");
        }
    }

    /** 读取主办组织并确认存在且启用，否则返回资源不存在。 */
    public OrganizationDO requireActiveOrganization(Long organizationId) {
        OrganizationDO organization = organizationId == null
                ? null
                : organizationMapper.selectById(organizationId);
        if (organization == null || !Integer.valueOf(1).equals(organization.getStatus())) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), "组织不存在或不可用");
        }
        return organization;
    }

    /**
     * 把数据库中的省份代码规范成数字。
     *
     * <p>省份代码在部分表/用户信息中以字符串保存，范围服务使用 Long；非法或空白值返回 null，
     * 表示无法确定省份可见范围，而不是抛异常阻断普通页面查询。</p>
     */
    public Long normalizeProvince(String provinceCode) {
        if (provinceCode == null || provinceCode.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(provinceCode.trim());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    /** 构造数据范围不足的统一业务异常。 */
    private BizException dataForbidden(String message) {
        return new BizException(ErrorCode.DATA_FORBIDDEN.getCode(), message);
    }
}
