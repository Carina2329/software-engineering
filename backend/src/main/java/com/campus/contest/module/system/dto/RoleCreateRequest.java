package com.campus.contest.module.system.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * EP-074 创建角色请求体。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 角色管理 → 请求体 DTO（只承载数据与字段级校验，不含业务逻辑）。</li>
 *   <li>字段与契约：与 docs/api/openapi-v1.json 的 RoleCreateRequest 一致，共 3 个字段：
 *       {@code role_code}、{@code role_name}、{@code data_scope}。</li>
 *   <li>校验分担：本 DTO 负责「格式类」基础校验（非空、长度、编码正则）；
 *       data_scope 的具体枚举与大小写归一化、role_code 唯一性、幂等由 RoleServiceImpl 负责。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>Bean Validation 通过注解在进入 Controller 方法前完成第一道校验，失败由公共异常处理器统一转 400；</li>
 *   <li>Service 会再按同一套规则做一次归一化校验，保证绕过 HTTP 入口（如内部调用）时规则仍然成立；</li>
 *   <li>{@code @JsonProperty} 使用下划线命名与 JSON 契约对齐，Java 侧保持驼峰。</li>
 * </ul>
 */
@Data
public class RoleCreateRequest {

    /** 角色编码：必填，2～16 位大写字母/数字/下划线且以大写字母开头，全局唯一。 */
    @NotBlank(message = "role_code 不能为空") // 非空校验：null、空串、纯空白都不允许
    @Size(min = 2, max = 16, message = "role_code 长度必须为 2-16 位") // 长度范围校验：2～16 位
    @Pattern(
            regexp = "^[A-Z][A-Z0-9_]{1,15}$", // 正则：首字符必须是大写字母，后 1～15 位只能是大写字母、数字或下划线
            message = "role_code 必须为 2-16 位大写字母、数字或下划线，且以大写字母开头"
    )
    @JsonProperty("role_code") // 序列化/反序列化字段名与契约一致
    private String roleCode;

    /** 角色名称：必填，1～32 位，保存前会被 Service 去除首尾空白。 */
    @NotBlank(message = "role_name 不能为空") // 非空校验
    @Size(min = 1, max = 32, message = "role_name 长度必须为 1-32") // 长度上限 32
    @JsonProperty("role_name") // 契约字段名
    private String roleName;

    /**
     * 数据范围：必填。
     * 这里只做 @NotBlank，不限制成固定枚举——具体枚举校验与大小写归一化由 Service 完成，
     * 这样未来契约扩展枚举值时不需要改 DTO 的校验注解。
     */
    @NotBlank(message = "data_scope 不能为空") // 非空校验；枚举值范围留给 Service 判断
    @JsonProperty("data_scope") // 契约字段名
    private String dataScope;
}