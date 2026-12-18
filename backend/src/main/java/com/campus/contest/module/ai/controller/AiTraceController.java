package com.campus.contest.module.ai.controller;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.Result;
import com.campus.contest.module.ai.entity.AiCallLogDO;
import com.campus.contest.module.ai.mapper.AiCallLogMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * EP-126：AI 调用明细只读查询。
 *
 * <p>只返回 trace、延迟、token、工具/检索/校验摘要，不返回 prompt 原文、
 * 文档正文或用户个人信息。</p>
 */
@RestController
@RequestMapping("/api/v1/ai")
@RequiredArgsConstructor
public class AiTraceController {

    private final AiCallLogMapper callLogMapper;
    private final ObjectMapper objectMapper;

    @GetMapping("/traces/{traceId}")
    @PreAuthorize("hasAuthority('ai:trace:read') and hasRole('ADMIN')")
    public Result<Map<String, Object>> trace(@PathVariable("traceId") String traceId) {
        AiCallLogDO log = callLogMapper.selectOne(Wrappers.<AiCallLogDO>lambdaQuery()
                .eq(AiCallLogDO::getTraceId, traceId)
                .orderByDesc(AiCallLogDO::getId)
                .last("LIMIT 1"));
        if (log == null) {
            throw new BizException(
                    ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                    ErrorCode.RESOURCE_NOT_FOUND.getMessage()
            );
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("trace_id", log.getTraceId());
        result.put("message_id", log.getMessageId() == null ? null : String.valueOf(log.getMessageId()));
        result.put("intent", log.getIntent());
        result.put("prompt_version", log.getPromptVersion());
        result.put("model", log.getModel());
        result.put("status", log.getStatus());
        result.put("error_code", log.getErrorCode());
        result.put("tokens_in", log.getTokensIn());
        result.put("tokens_out", log.getTokensOut());
        result.put("model_first_token_ms", log.getModelFirstTokenMs());
        result.put("first_byte_ms", log.getFirstByteMs());
        result.put("total_ms", log.getTotalMs());
        result.put("tool", readJson(log.getToolJson()));
        result.put("retrieval", readJson(log.getRetrievalJson()));
        result.put("guard", readJson(log.getGuardJson()));
        result.put("created_at", log.getCreatedAt() == null
                ? null
                : log.getCreatedAt()
                        .atZone(java.time.ZoneId.of("Asia/Shanghai"))
                        .toOffsetDateTime()
                        .toString());
        return Result.ok(result);
    }

    private JsonNode readJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(raw);
        } catch (Exception exception) {
            return null;
        }
    }
}
