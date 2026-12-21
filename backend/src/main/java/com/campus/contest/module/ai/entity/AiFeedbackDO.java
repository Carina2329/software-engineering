package com.campus.contest.module.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 回答反馈实体，对应表 ai_feedback。
 *
 * <p>记录用户对某条 AI 回答的评价与可选原因，用于后续质量分析。</p>
 */
@Data
@TableName("ai_feedback")
public class AiFeedbackDO {

    /** 主键，使用雪花算法生成。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    /** 被反馈的 AI 消息 ID。 */
    private Long messageId;
    /** 提交反馈的用户 ID。 */
    private Long userId;
    /** 评价结果编码，取值为 UP 或 DOWN。 */
    private String rating;
    /** 反馈的文字原因，可为空。 */
    private String reason;
    /** 记录创建时间。 */
    private LocalDateTime createdAt;
    /** 记录最近更新时间。 */
    private LocalDateTime updatedAt;
}
