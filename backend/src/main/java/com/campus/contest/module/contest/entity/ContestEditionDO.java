package com.campus.contest.module.contest.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("contest_edition")
/** 竞赛届次表 contest_edition 的持久化实体，表示某一届具体比赛。 */
public class ContestEditionDO {

    /** 届次主键，自增；也是 ES 文档 _id 的来源。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所属竞赛系列 ID。 */
    private Long contestId;
    /** 主办组织 ID，用于数据范围和单位归属。 */
    private Long ownerOrgId;
    /** 届次名称，例如 2026 年全国大学生数学建模竞赛。 */
    private String editionName;
    /** 举办年份。 */
    private Integer year;
    /** 级别 SCHOOL/PROVINCE/NATIONAL。 */
    private String level;
    /** 校级比赛所属学校 ID；非校级通常为空。 */
    private Long schoolId;
    /** 省级比赛所属省份编码；非省级通常为空。 */
    private String provinceCode;
    /** 届次状态数据库值 0~5，对应 EditionStatus。 */
    private Integer status;
    /** 报名截止、作品截止、评审开始、公示开始、公示结束时间。 */
    private LocalDateTime registerDeadline;
    private LocalDateTime workDeadline;
    private LocalDateTime reviewStart;
    private LocalDateTime publishStart;
    private LocalDateTime publishEnd;
    /** 队伍人数范围与模式。 */
    private Integer minTeamSize;
    private Integer maxTeamSize;
    private String teamSizeMode;
    /** 每位教师最多确认指导的队伍数。 */
    private Integer maxTeamsPerTeacher;
    /** 可见范围 DRAFT/UNLISTED/SCHOOL/PROVINCE/PUBLIC。 */
    private String visibility;
    /** 报名入口模式 OPEN/INVITED/QUALIFIED。 */
    private String entryMode;
    /** 是否允许跨校组队：1 允许，0 不允许。 */
    private Integer crossSchoolTeamAllowed;
    /** 创建、修改时间和操作人。 */
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    /** 逻辑删除标记和时间。 */
    @TableLogic
    private Integer deleted;
    private LocalDateTime deletedAt;
    /** 乐观锁版本号。 */
    @Version
    private Integer version;
}
