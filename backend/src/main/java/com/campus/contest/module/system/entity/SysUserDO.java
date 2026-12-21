package com.campus.contest.module.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import com.campus.contest.module.system.crypto.EncryptedEmailTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * sys_user 表实体：用户账号 + 学生/教师个人档案字段（个人档案不另建表，直接存在用户表上）。
 *
 * <p><b>【功能说明】</b></p>
 * <ul>
 *   <li>写入来源：注册/找回密码（AccountServiceImpl）、个人档案修改（ProfileServiceImpl#doUpdateMyProfile，EP-004）、
 *       管理员修改用户状态与角色（UserAccessServiceImpl，EP-007）、学校归属审核。</li>
 *   <li>个人档案字段：realName、studentNo、schoolId、college、major、grade、title、researchArea、maxTeams、
 *       schoolVerificationStatus/schoolReviewedBy/schoolReviewedAt/schoolReviewReason（学校归属状态机）。</li>
 *   <li>乐观锁：{@link #version} 标注 @Version，MyBatis-Plus OptimisticLockerInnerInterceptor 在 updateById 时
 *       自动追加 WHERE version = ?，并回写 version+1；影响行数为 0 表示版本冲突（业务码 20001 / HTTP 409）。</li>
 *   <li>逻辑删除：{@link #deleted} 标注 @TableLogic，普通 Mapper 查询自动追加 deleted = 0；
 *       学号唯一预检（SysUserMapper 的原生 SQL）故意绕过该过滤，以与数据库唯一索引保持一致。</li>
 *   <li>敏感字段：passwordHash 只保存 BCrypt 哈希，任何接口 VO 都不返回；email 通过
 *       {@link EncryptedEmailTypeHandler} 在读写时加解密，emailHash 用于全平台唯一与等值查询。</li>
 * </ul>
 */
@Data
@TableName(value = "sys_user", autoResultMap = true)
public class SysUserDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String username;
    private String realName;
    private String passwordHash;
    @TableField(typeHandler = EncryptedEmailTypeHandler.class)
    private String email;
    private String emailHash;
    private String studentNo;
    private Long schoolId;
    private String schoolVerificationStatus;
    private Long schoolReviewedBy;
    private LocalDateTime schoolReviewedAt;
    private String schoolReviewReason;
    private String college;
    private String major;
    private String grade;
    private String skillTags;
    private String title;
    private String researchArea;
    private Integer maxTeams;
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
