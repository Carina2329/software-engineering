package com.campus.contest.security;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Spring Security 认证主体，仅保存当前请求所需的非敏感会话信息。
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>由 {@link AuthSession}（Redis 会话，登录时依据 AuthorizationSnapshotService 的授权快照创建）经 toPrincipal() 转换而来，
 *       在 {@link JwtAuthenticationFilter} 中放入 SecurityContext。</li>
 *   <li>字段：userId 用户 ID、sessionId 会话 ID、roleCodes 角色编码、permissionCodes 权限码（sys_menu.perms）、
 *       dataScopes 数据范围；紧凑构造器对 null 做空集合兜底并 Set.copyOf 不可变拷贝，防止请求处理中被篡改。</li>
 *   <li>authorities()：把 roleCodes 映射为 ROLE_&lt;角色码&gt;，permissionCodes 原样作为 GrantedAuthority；
 *       因此 @PreAuthorize("hasAuthority('system:role:list')") 校验的是 permissionCodes，hasRole('ADMIN') 校验的是 roleCodes。</li>
 * </ul>
 */
public record AuthenticatedUser(
        Long userId,
        String sessionId,
        Set<String> roleCodes,
        Set<String> permissionCodes,
        Set<String> dataScopes
) {

    /** 紧凑构造器：null 集合归一为空集合并做防御性不可变拷贝。 */
    public AuthenticatedUser {
        roleCodes = roleCodes == null ? Set.of() : Set.copyOf(roleCodes);
        permissionCodes = permissionCodes == null ? Set.of() : Set.copyOf(permissionCodes);
        dataScopes = dataScopes == null ? Set.of() : Set.copyOf(dataScopes);
    }

    /** 转换为 Spring Security 权限集合：角色码加 ROLE_ 前缀，权限码原样保留，去重后返回不可变集合。 */
    public Collection<? extends GrantedAuthority> authorities() {
        Set<GrantedAuthority> authorities = new LinkedHashSet<>();
        roleCodes.forEach(role -> authorities.add(new SimpleGrantedAuthority("ROLE_" + role)));
        permissionCodes.forEach(permission -> authorities.add(new SimpleGrantedAuthority(permission)));
        return Set.copyOf(authorities);
    }
}
