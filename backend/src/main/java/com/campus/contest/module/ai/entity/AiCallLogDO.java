package com.campus.contest.module.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 调用日志实体，对应表 ai_call_log。
 *
 * <p>记录一次问答调用的追踪、耗时、token 用量与工具/检索/守卫摘要，
 * 供 EP-128 只读查询与质量观测使用，不保存 prompt 原文与文档正文。</p>
 */
@Data
@TableName("ai_call_log")
public class AiCallLogDO {

    /** 主键，使用雪花算法生成。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    /** 调用链追踪 ID，用于串联同一次请求的日志与回答。 */
    private String traceId;
    /** 发起调用的用户 ID。 */
    private Long userId;
    /** 对话会话 ID。 */
    private String conversationId;
    /** 对应的 AI 消息 ID。 */
    private Long messageId;
    /** 识别出的用户意图编码。 */
    private String intent;
    /** 本次调用使用的提示词模板版本。 */
    private String promptVersion;
    /** 实际调用的模型名称。 */
    private String model;
    /** 输入 token 数。 */
    private Integer tokensIn;
    /** 输出 token 数。 */
    private Integer tokensOut;
    /** 模型生成首 token 的耗时（毫秒）。 */
    private Long modelFirstTokenMs;
    /** 服务端产生首字节的耗时（毫秒）。 */
    private Long firstByteMs;
    /** 整次调用总耗时（毫秒）。 */
    private Long totalMs;
    /** 工具调用摘要 JSON。 */
    private String toolJson;
    /** 知识库检索摘要 JSON。 */
    private String retrievalJson;
    /** 后置守卫校验统计 JSON。 */
    private String guardJson;
    /** 调用状态编码。 */
    private String status;
    /** 失败时的业务错误码。 */
    private Integer errorCode;
    /** 记录创建时间。 */
    private LocalDateTime createdAt;
}
