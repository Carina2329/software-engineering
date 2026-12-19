package com.campus.contest.ai.config;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * AI 助手配置。
 *
 * <p>公共 application.yml 不在本任务修改范围，因此这里通过 {@code @Value}
 * 的嵌套占位符同时支持环境变量（AI_*）与可选的 app.ai.* 配置；默认关闭，
 * 未部署模型时原有业务页面和确定性检查不受影响。</p>
 */
@Getter
@Component
public class AiProperties {

    @Value("${AI_ENABLED:${app.ai.enabled:false}}")
    private boolean enabled;

    @Value("${AI_CHAT_BASE_URL:${app.ai.chat.base-url:http://127.0.0.1:8001/v1}}")
    private String chatBaseUrl;

    @Value("${AI_CHAT_MODEL:${app.ai.chat.model:qwen3-8b-awq}}")
    private String chatModel;

    @Value("${AI_CHAT_API_KEY:${app.ai.chat.api-key:}}")
    private String chatApiKey;

    @Value("${AI_CHAT_TIMEOUT:${app.ai.chat.timeout:30s}}")
    private Duration chatTimeout;

    /**
     * 是否允许模型进入「思考模式」。留空表示不向服务端传该字段（沿用服务端默认）。
     * 托管 Qwen3 系列默认开启思考，会与严格 JSON 输出冲突（思考标记混进 content），
     * 因此托管通道显式传 false。
     */
    @Value("${AI_CHAT_ENABLE_THINKING:${app.ai.chat.enable-thinking:}}")
    private String chatEnableThinking;

    @Value("${AI_EMBED_BASE_URL:${app.ai.embedding.base-url:http://127.0.0.1:9997/v1}}")
    private String embedBaseUrl;

    @Value("${AI_EMBED_MODEL:${app.ai.embedding.model:bge-m3}}")
    private String embedModel;

    @Value("${AI_EMBED_API_KEY:${app.ai.embedding.api-key:}}")
    private String embedApiKey;

    @Value("${AI_EMBED_DIMENSION:${app.ai.embedding.dimension:1024}}")
    private int embedDimension;

    @Value("${AI_KB_INDEX:${app.ai.knowledge.index:contest_kb_chunks_v1}}")
    private String knowledgeIndex;

    @Value("${AI_KB_ALIAS:${app.ai.knowledge.alias:kb_chunk_live}}")
    private String knowledgeAlias;

    @Value("${AI_KB_CHUNK_SIZE:${app.ai.knowledge.chunk-size:500}}")
    private int chunkSize;

    @Value("${AI_KB_CHUNK_OVERLAP:${app.ai.knowledge.chunk-overlap:50}}")
    private int chunkOverlap;

    @Value("${AI_KB_TOP_K:${app.ai.knowledge.top-k:5}}")
    private int topK;

    @Value("${AI_KB_MIN_KEYWORD_COVERAGE:${app.ai.knowledge.min-keyword-coverage:0.66}}")
    private double minKeywordCoverage;

    @Value("${AI_KB_INGEST_ENABLED:${app.ai.knowledge.ingest.enabled:false}}")
    private boolean ingestEnabled;

    @Value("${AI_KB_INGEST_DIR:${app.ai.knowledge.ingest.dir:}}")
    private String ingestDir;

    @Value("${AI_KB_INGEST_EDITION_ID:${app.ai.knowledge.ingest.edition-id:}}")
    private String ingestEditionId;

    @Value("${AI_LIMIT_PER_MINUTE:${app.ai.limit.per-minute:20}}")
    private int perMinute;

    @Value("${AI_LIMIT_PER_DAY:${app.ai.limit.per-day:200}}")
    private int perDay;

    @Value("${AI_GLOBAL_CONCURRENCY:${app.ai.limit.global-concurrency:4}}")
    private int globalConcurrency;

    @Value("${AI_QUEUE_TIMEOUT:${app.ai.limit.queue-timeout:15s}}")
    private Duration queueTimeout;

    @Value("${AI_PROMPT_VERSION:v2}")
    private String promptVersion;

    @Value("${AI_ES_URI:${SEARCH_ELASTICSEARCH_URIS:http://127.0.0.1:9200}}")
    private String elasticsearchUri;
}
