package com.campus.contest.module.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 对话消息实体，对应表 ai_message。
 *
 * <p>保存用户与助手在某个会话中的消息内容、引用与事实快照以及追踪 ID；
 * deleted 字段为逻辑删除标记。</p>
 */
@Data
@TableName("ai_message")
public class AiMessageDO {

    /** 主键，使用雪花算法生成。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    /** 所属用户 ID。 */
    private Long userId;
    /** 对话会话 ID。 */
    private String conversationId;
    /** 消息角色（如 user / assistant）。 */
    private String role;
    /** 消息正文内容。 */
    private String content;
    /** 回答引用出处列表 JSON。 */
    private String citationsJson;
    /** 回答所依据的事实快照 JSON。 */
    private String factsJson;
    /** 关联的调用链追踪 ID。 */
    private String traceId;
    /** 逻辑删除标记，MyBatis-Plus 查询自动过滤已删除记录。 */
    @TableLogic
    private Integer deleted;
    /** 记录创建时间。 */
    private LocalDateTime createdAt;
}
