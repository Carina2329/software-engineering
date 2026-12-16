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
 * EP-124：AI 助手可用性检查（不返回密钥与内部地址）。
 */
@RestController
@RequestMapping("/api/v1/ai")
@RequiredArgsConstructor
public class AiHealthController {

    private final AiProperties properties;
    private final KnowledgeIndexGateway indexGateway;

    @GetMapping("/health")
    @PreAuthorize("isAuthenticated()")
    public Result<Map<String, Object>> health() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", properties.isEnabled());
        result.put("model", properties.getChatModel());
        result.put("embedding_model", properties.getEmbedModel());
        result.put("knowledge_index", properties.getKnowledgeIndex());
        result.put("knowledge_alias", properties.getKnowledgeAlias());
        result.put("knowledge_available", indexGateway.available());
        result.put("prompt_version", properties.getPromptVersion());
        return Result.ok(result);
    }
}
