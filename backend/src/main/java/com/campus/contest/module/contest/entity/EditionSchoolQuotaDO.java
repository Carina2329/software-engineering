package com.campus.contest.module.contest.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("edition_school_quota")
/** 届次下的学校名额表 edition_school_quota 的持久化实体。 */
public class EditionSchoolQuotaDO {

    /** 名额主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所属届次 ID。 */
    private Long editionId;
    /** 适用学校组织 ID。 */
    private Long schoolId;
    /** 该学校最多可报名队伍数。 */
    private Integer maxTeams;
    /** 已使用名额数。 */
    private Integer usedTeams;
    /** 创建和更新审计字段。 */
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    /** 逻辑删除与乐观锁。 */
    @TableLogic
    private Integer deleted;
    @Version
    private Integer version;
}
