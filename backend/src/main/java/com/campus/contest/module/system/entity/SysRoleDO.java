package com.campus.contest.module.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * sys_role 表实体：系统角色（ADMIN/STUDENT/TEACHER/REVIEWER 等全局基础角色与自定义角色）。
 *
 * <p><b>【功能说明】</b></p>
 * <ul>
 *   <li>写入来源：角色管理接口 EP-074 创建角色（RoleServiceImpl#doCreateRole）、
 *       EP-075 修改角色（RoleServiceImpl#doUpdateRole，可改 roleName/dataScope）。</li>
 *   <li>roleCode 全表唯一（数据库唯一索引 + 预检 + 捕获 DuplicateKeyException）；roleName ≤32 字符；
 *       dataScope 为 8 个枚举值之一（ALL/SELF/TEAM/GUIDED/ASSIGNED/ORGANIZATION/PROVINCE/EVENT）。</li>
 *   <li>乐观锁：{@link #version} 标注 @Version，EP-075 与 EP-078（替换权限时递增角色版本）都依赖它防止并发覆盖。</li>
 *   <li>逻辑删除：@TableLogic 自动过滤 deleted = 1；角色权限关联存于 sys_role_menu。</li>
 * </ul>
 */
@Data
@TableName("sys_role")
public class SysRoleDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String roleCode;
    private String roleName;
    private String dataScope;
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    @TableLogic
    private Integer deleted;
    private LocalDateTime deletedAt;
    @Version
    private Integer version;
}
