package com.campus.contest.module.contest.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("contest")
/**
 * 竞赛系列主档表 contest 的持久化实体。
 *
 * <p>这里存竞赛名称、系列编码、级别、分类、主办方和简介；具体一届比赛的信息在 ContestEditionDO。
 * 一个竞赛系列可以有多个届次。</p>
 */
public class ContestDO {

    /** 竞赛系列主键，自增。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 竞赛系列名称，搜索文档中权重最高。 */
    private String contestName;
    /** 竞赛系列编码，同一系列唯一。 */
    private String seriesCode;
    /** 级别 SCHOOL/PROVINCE/NATIONAL。 */
    private String level;
    /** 分类编码，来自启用的 CONTEST_CATEGORY 字典项。 */
    private String category;
    /** 主办方名称。 */
    private String organizer;
    /** 竞赛简介，搜索时低权重匹配。 */
    private String intro;
    /** 创建时间、创建人。 */
    private LocalDateTime createdAt;
    private Long createdBy;
    /** 最后修改时间、修改人。 */
    private LocalDateTime updatedAt;
    private Long updatedBy;
    /** 逻辑删除标记：1 已删，0 有效；MyBatis-Plus 自动过滤。 */
    @TableLogic
    private Integer deleted;
    /** 逻辑删除时间。 */
    private LocalDateTime deletedAt;
    /** 乐观锁版本号；更新时必须带 version，防并发覆盖。 */
    @Version
    private Integer version;
}
