package com.campus.contest.module.review.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("review_assignment")
public class ReviewAssignmentDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long editionId;
    private Long submissionId;
    private Long reviewerId;
    private Integer status;
    private BigDecimal totalScore;
    private String comment;
    private LocalDateTime submittedAt;
    private String cancelReason;
    private LocalDateTime cancelledAt;
    private Long cancelledBy;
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
