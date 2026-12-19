package com.campus.contest.module.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ai_call_log")
public class AiCallLogDO {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private String traceId;
    private Long userId;
    private String conversationId;
    private Long messageId;
    private String intent;
    private String promptVersion;
    private String model;
    private Integer tokensIn;
    private Integer tokensOut;
    private Long modelFirstTokenMs;
    private Long firstByteMs;
    private Long totalMs;
    private String toolJson;
    private String retrievalJson;
    private String guardJson;
    private String status;
    private Integer errorCode;
    private LocalDateTime createdAt;
}
