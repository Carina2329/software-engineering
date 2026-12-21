package com.campus.contest.module.ai.controller;

import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.common.Result;
import com.campus.contest.module.knowledge.service.KnowledgeIndexGateway;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * EP-127：AI 助手可用性检查（不返回密钥与内部地址）。
 */
@RestController
@RequestMapping("/api/v1/ai")
@RequiredArgsConstructor
public class AiHealthController {

    private final AiProperties properties;
    private final KnowledgeIndexGateway indexGateway;

    /**
     * 查询 AI 助手配置与知识库可用性。
     *
     * <p>仅返回开关、模型名、索引/别名、提示词版本和知识库是否可用等非敏感摘要，
     * 不暴露 API Key、内部服务地址等敏感配置；按固定顺序构造 LinkedHashMap 便于前端展示。</p>
     *
     * @return 统一响应结构，data 为可用性摘要
     */
    @GetMapping("/health")
    @PreAuthorize("isAuthenticated()")
    public Result<Map<String, Object>> health() {
        // 用有序 Map 按固定顺序组装可用性摘要，便于前端展示
        Map<String, Object> result = new LinkedHashMap<>();
        // AI 助手总开关是否开启
        result.put("enabled", properties.isEnabled());
        // 当前使用的聊天模型名
        result.put("model", properties.getChatModel());
        // 当前使用的 Embedding 模型名
        result.put("embedding_model", properties.getEmbedModel());
        // 知识库索引名
        result.put("knowledge_index", properties.getKnowledgeIndex());
        // 知识库别名
        result.put("knowledge_alias", properties.getKnowledgeAlias());
        // 知识库当前是否可用（由索引网关实时判断）
        result.put("knowledge_available", indexGateway.available());
        // 当前提示词版本
        result.put("prompt_version", properties.getPromptVersion());
        // 包装成统一成功响应返回
        return Result.ok(result);
    }
}
