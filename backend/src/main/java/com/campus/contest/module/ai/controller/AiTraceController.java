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
 * EP-128：AI 调用明细只读查询。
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

    /**
     * 按 traceId 查询最近一条 AI 调用明细。
     *
     * <p>需要同时具备 ai:trace:read 权限和管理员角色。同一 traceId 可能存在多条记录，
     * 按主键倒序取最新一条；不存在时返回资源不存在（RESOURCE_NOT_FOUND）。
     * 响应只暴露摘要与三段 JSON（工具、检索、守卫），时间按 Asia/Shanghai 输出。</p>
     *
     * @param traceId 调用链追踪 ID
     * @return 统一响应结构，data 为脱敏后的调用摘要
     */
    @GetMapping("/traces/{traceId}")
    @PreAuthorize("hasAuthority('ai:trace:read') and hasRole('ADMIN')")
    public Result<Map<String, Object>> trace(@PathVariable("traceId") String traceId) {
        // 按 traceId 查询调用日志，并按主键倒序只取最新一条
        AiCallLogDO log = callLogMapper.selectOne(Wrappers.<AiCallLogDO>lambdaQuery()
                // 查询条件：trace_id 等于传入值
                .eq(AiCallLogDO::getTraceId, traceId)
                // 按主键 id 倒序，保证最新记录排在前面
                .orderByDesc(AiCallLogDO::getId)
                // 只取第一条，等价于 LIMIT 1
                .last("LIMIT 1"));
        // 没有查到记录时返回资源不存在错误
        if (log == null) {
            // 抛出资源不存在业务异常，由全局异常处理映射为对应 HTTP 状态
            throw new BizException(
                    ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                    ErrorCode.RESOURCE_NOT_FOUND.getMessage()
            );
        }
        // 用有序 Map 组装脱敏后的调用摘要
        Map<String, Object> result = new LinkedHashMap<>();
        // 调用链追踪 ID
        result.put("trace_id", log.getTraceId());
        // 消息 ID 转成字符串，为空时保持 null
        result.put("message_id", log.getMessageId() == null ? null : String.valueOf(log.getMessageId()));
        // 识别出的用户意图
        result.put("intent", log.getIntent());
        // 使用的提示词版本
        result.put("prompt_version", log.getPromptVersion());
        // 使用的模型名
        result.put("model", log.getModel());
        // 本次调用状态
        result.put("status", log.getStatus());
        // 失败时的错误码
        result.put("error_code", log.getErrorCode());
        // 输入 token 数
        result.put("tokens_in", log.getTokensIn());
        // 输出 token 数
        result.put("tokens_out", log.getTokensOut());
        // 模型首 token 延迟（毫秒）
        result.put("model_first_token_ms", log.getModelFirstTokenMs());
        // 首个字节延迟（毫秒）
        result.put("first_byte_ms", log.getFirstByteMs());
        // 总耗时（毫秒）
        result.put("total_ms", log.getTotalMs());
        // 工具调用摘要 JSON，解析失败时返回 null
        result.put("tool", readJson(log.getToolJson()));
        // 检索摘要 JSON，解析失败时返回 null
        result.put("retrieval", readJson(log.getRetrievalJson()));
        // 守卫校验摘要 JSON，解析失败时返回 null
        result.put("guard", readJson(log.getGuardJson()));
        // 创建时间：为空时返回 null，否则按北京时间转成带偏移量的 ISO 字符串
        result.put("created_at", log.getCreatedAt() == null
                ? null
                : log.getCreatedAt()
                        .atZone(java.time.ZoneId.of("Asia/Shanghai"))
                        .toOffsetDateTime()
                        .toString());
        // 包装成统一成功响应返回
        return Result.ok(result);
    }

    /**
     * 把日志中的 JSON 字符串解析为树节点；为空或解析失败时返回 null，不阻断明细查询。
     */
    private JsonNode readJson(String raw) {
        // JSON 字符串为空或空白时直接返回 null
        if (raw == null || raw.isBlank()) {
            // 空字符串无需解析，直接返回 null
            return null;
        }
        // 尝试解析 JSON，解析异常不向上抛出
        try {
            // 把 JSON 字符串解析成树节点
            return objectMapper.readTree(raw);
        } catch (Exception exception) {
            // 解析失败时返回 null，不阻断明细查询
            return null;
        }
    }
}
