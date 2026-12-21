package com.campus.contest.module.ai.tool;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.organization.entity.OrganizationDO;
import com.campus.contest.module.organization.mapper.OrganizationMapper;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.security.AuthenticatedUser;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 当前用户最小上下文：只返回角色、学校、学校归属状态与数据范围。
 * 不返回姓名、学院、专业、年级、学号、邮箱、手机。
 */
@Component
@RequiredArgsConstructor
public class GetMyContextTool implements AiTool {

    private final CurrentUserProvider currentUserProvider;
    private final SysUserMapper userMapper;
    private final OrganizationMapper organizationMapper;

    /** 工具名固定为 getMyContext，供注册表分发与模型 tools 定义引用。 */
    @Override
    public String name() {
        // 返回固定工具名 getMyContext。
        return "getMyContext";
    }

    /**
     * 读取当前登录用户的最小身份上下文。
     *
     * <p>角色码与数据范围来自认证主体 principal 并排序输出，保证结果稳定；用户类型
     * 按固定优先级归一；学校 ID、认证状态与是否已认证来自用户表；学校名称与省份码
     * 按学校 ID 反查组织表，用户未关联学校或学校缺失时对应字段为 null。整个结果只
     * 包含角色、学校与范围信息，不包含任何个人身份细节。</p>
     *
     * <p>未认证或 principal 类型不符时由 {@link #currentPrincipal} 抛 UNAUTHENTICATED。</p>
     */
    @Override
    public ToolResult execute(ToolRequest request) {
        // 从 Spring Security 上下文取当前已认证主体，未认证会抛异常。
        AuthenticatedUser principal = currentPrincipal();
        // 从认证上下文取当前用户 ID。
        Long userId = currentUserProvider.requireUserId();
        // 按用户 ID 查询用户记录，获取学校与认证状态。
        SysUserDO user = userMapper.selectById(userId);
        // 创建有序 facts 映射承载最小上下文。
        Map<String, Object> facts = new LinkedHashMap<>();
        // 角色与数据范围排序后输出，避免集合顺序随查询变化。
        List<String> roles = principal.roleCodes().stream().sorted().toList();
        // 写入排序后的角色码列表。
        facts.put("role_codes", roles);
        // 按固定优先级把角色列表归一为用户类型。
        facts.put("user_type", userType(roles));
        // 写入排序后的数据范围列表。
        facts.put("data_scopes", principal.dataScopes().stream().sorted().toList());
        // 写入用户所属学校 ID，用户缺失或未关联学校时为 null。
        facts.put("school_id", user == null || user.getSchoolId() == null ? null : user.getSchoolId());
        // 写入学校归属认证状态，用户缺失时为 null。
        facts.put("school_verification_status",
                user == null ? null : user.getSchoolVerificationStatus());
        // 是否已认证只认 VERIFIED（忽略大小写），其余状态或用户缺失均为 false。
        facts.put("school_verified",
                user != null && "VERIFIED".equalsIgnoreCase(user.getSchoolVerificationStatus()));
        // 学校名称与省份码需按学校组织 ID 反查，缺失时统一为 null。
        OrganizationDO school = user == null || user.getSchoolId() == null
                ? null
                : organizationMapper.selectById(user.getSchoolId());
        // 写入学校名称，未查到学校时为 null。
        facts.put("school_name", school == null ? null : school.getOrgName());
        // 写入学校所在省份码，未查到学校时为 null。
        facts.put("province_code", school == null ? null : school.getProvinceCode());
        // 返回最小上下文工具结果。
        return new ToolResult(name(), facts);
    }

    /**
     * 从 Spring Security 上下文取出已认证的主体。
     *
     * <p>认证对象为空、未通过认证或主体类型不是 {@link AuthenticatedUser} 时，统一抛
     * 未认证业务异常，拒绝继续执行，避免匿名访问读取任何上下文数据。</p>
     */
    private AuthenticatedUser currentPrincipal() {
        // 从 Spring Security 上下文取出当前认证对象。
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        // 认证对象为空、未认证或主体类型不符时一律拒绝。
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {
            // 抛出未认证业务异常，避免匿名访问读取上下文。
            throw new BizException(
                    ErrorCode.UNAUTHENTICATED.getCode(),
                    ErrorCode.UNAUTHENTICATED.getMessage()
            );
        }
        // 返回类型匹配的已认证主体。
        return principal;
    }

    /**
     * 按固定优先级 ADMIN → TEACHER → REVIEWER → STUDENT 归一用户类型，
     * 多角色时取优先级最高者；无任何角色返回 USER，否则返回排序后的第一个角色码。
     */
    private static String userType(List<String> roleCodes) {
        // 按固定优先级依次检查角色列表。
        for (String role : List.of("ADMIN", "TEACHER", "REVIEWER", "STUDENT")) {
            // 角色列表包含当前优先级角色即返回该角色。
            if (roleCodes.contains(role)) {
                return role;
            }
        }
        // 无任何已知角色时返回 USER，否则返回排序后的第一个角色码。
        return roleCodes.isEmpty() ? "USER" : roleCodes.get(0);
    }
}
