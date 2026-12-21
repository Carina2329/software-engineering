package com.campus.contest.module.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * sys_menu 表实体：目录、菜单、按钮与 API 权限的统一资源树（RBAC 权限码的唯一来源）。
 *
 * <p><b>【功能说明】</b></p>
 * <ul>
 *   <li>资源层级：parentId 指向父节点（null 为根）；menuType 1=DIRECTORY 目录、2=MENU 菜单、3=BUTTON 按钮/API 权限；
 *       perms 为权限编码（如 system:role:list、review:result:view），后端 @PreAuthorize("hasAuthority('...')") 校验的值即来自此列。</li>
 *   <li>展示属性：path 前端路由、sortNo 排序、visible=1 显示/0 隐藏、status=1 启用/0 停用。</li>
 *   <li>读取接口：EP-076 GET /api/v1/menus（全量资源树，供角色授权勾选）、EP-008 GET /api/v1/menus/current
 *       （按当前用户角色过滤后的菜单树）；资源定义只由代码与初始化 SQL 管理，不提供动态新增接口。</li>
 *   <li>逻辑删除 @TableLogic；version 为统一实体规范保留的乐观锁字段。</li>
 * </ul>
 */
@Data
@TableName("sys_menu")
public class SysMenuDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long parentId;
    private String menuName;
    private Integer menuType;
    private String path;
    private String perms;
    private Integer sortNo;
    private Integer visible;
    private Integer status;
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
