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

    @Override
    public String name() {
        return "getMyContext";
    }

    @Override
    public ToolResult execute(ToolRequest request) {
        AuthenticatedUser principal = currentPrincipal();
        Long userId = currentUserProvider.requireUserId();
        SysUserDO user = userMapper.selectById(userId);
        Map<String, Object> facts = new LinkedHashMap<>();
        List<String> roles = principal.roleCodes().stream().sorted().toList();
        facts.put("role_codes", roles);
        facts.put("user_type", userType(roles));
        facts.put("data_scopes", principal.dataScopes().stream().sorted().toList());
        facts.put("school_id", user == null || user.getSchoolId() == null ? null : user.getSchoolId());
        facts.put("school_verification_status",
                user == null ? null : user.getSchoolVerificationStatus());
        facts.put("school_verified",
                user != null && "VERIFIED".equalsIgnoreCase(user.getSchoolVerificationStatus()));
        OrganizationDO school = user == null || user.getSchoolId() == null
                ? null
                : organizationMapper.selectById(user.getSchoolId());
        facts.put("school_name", school == null ? null : school.getOrgName());
        facts.put("province_code", school == null ? null : school.getProvinceCode());
        return new ToolResult(name(), facts);
    }

    private AuthenticatedUser currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {
            throw new BizException(
                    ErrorCode.UNAUTHENTICATED.getCode(),
                    ErrorCode.UNAUTHENTICATED.getMessage()
            );
        }
        return principal;
    }

    private static String userType(List<String> roleCodes) {
        for (String role : List.of("ADMIN", "TEACHER", "REVIEWER", "STUDENT")) {
            if (roleCodes.contains(role)) {
                return role;
            }
        }
        return roleCodes.isEmpty() ? "USER" : roleCodes.get(0);
    }
}
