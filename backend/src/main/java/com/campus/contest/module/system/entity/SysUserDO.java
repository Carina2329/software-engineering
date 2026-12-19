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
