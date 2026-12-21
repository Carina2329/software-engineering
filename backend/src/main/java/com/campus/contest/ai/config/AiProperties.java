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

    /** AI 助手总开关，默认 false；关闭时不影响原有业务页面和确定性检查。 */
    @Value("${AI_ENABLED:${app.ai.enabled:false}}")
    private boolean enabled;

    /** 聊天模型服务的基础地址（OpenAI 兼容前缀），默认指向本机 vLLM 的 /v1。 */
    @Value("${AI_CHAT_BASE_URL:${app.ai.chat.base-url:http://127.0.0.1:8001/v1}}")
    private String chatBaseUrl;

    /** 聊天模型名称，随请求体 model 字段发送。 */
    @Value("${AI_CHAT_MODEL:${app.ai.chat.model:qwen3-8b-awq}}")
    private String chatModel;

    /** 聊天模型 API Key；为空时不发送 Authorization 头。 */
    @Value("${AI_CHAT_API_KEY:${app.ai.chat.api-key:}}")
    private String chatApiKey;

    /** 单次聊天补全请求超时时间，默认 30 秒。 */
    @Value("${AI_CHAT_TIMEOUT:${app.ai.chat.timeout:30s}}")
    private Duration chatTimeout;

    /**
     * 是否允许模型进入「思考模式」。留空表示不向服务端传该字段（沿用服务端默认）。
     * 托管 Qwen3 系列默认开启思考，会与严格 JSON 输出冲突（思考标记混进 content），
     * 因此托管通道显式传 false。
     */
    @Value("${AI_CHAT_ENABLE_THINKING:${app.ai.chat.enable-thinking:}}")
    private String chatEnableThinking;

    /** Embedding 服务基础地址（OpenAI 兼容前缀），默认指向本机 Xinference 的 /v1。 */
    @Value("${AI_EMBED_BASE_URL:${app.ai.embedding.base-url:http://127.0.0.1:9997/v1}}")
    private String embedBaseUrl;

    /** Embedding 模型名称，默认 bge-m3。 */
    @Value("${AI_EMBED_MODEL:${app.ai.embedding.model:bge-m3}}")
    private String embedModel;

    /** Embedding 服务 API Key；为空时不发送 Authorization 头。 */
    @Value("${AI_EMBED_API_KEY:${app.ai.embedding.api-key:}}")
    private String embedApiKey;

    /** 向量维度，用于知识库索引映射与一致性校验，默认 1024。 */
    @Value("${AI_EMBED_DIMENSION:${app.ai.embedding.dimension:1024}}")
    private int embedDimension;

    /** 知识库 Elasticsearch 物理索引名。 */
    @Value("${AI_KB_INDEX:${app.ai.knowledge.index:contest_kb_chunks_v1}}")
    private String knowledgeIndex;

    /** 知识库索引别名，检索与入库切换时通过别名指向当前生效索引。 */
    @Value("${AI_KB_ALIAS:${app.ai.knowledge.alias:kb_chunk_live}}")
    private String knowledgeAlias;

    /** 知识库切块目标长度（字符数）。 */
    @Value("${AI_KB_CHUNK_SIZE:${app.ai.knowledge.chunk-size:500}}")
    private int chunkSize;

    /** 相邻切块之间的重叠长度（字符数），用于保留跨块语义。 */
    @Value("${AI_KB_CHUNK_OVERLAP:${app.ai.knowledge.chunk-overlap:50}}")
    private int chunkOverlap;

    /** 知识库检索返回的候选片段数量上限。 */
    @Value("${AI_KB_TOP_K:${app.ai.knowledge.top-k:5}}")
    private int topK;

    /** 检索片段的最低关键词覆盖率阈值，低于该值视为弱相关。 */
    @Value("${AI_KB_MIN_KEYWORD_COVERAGE:${app.ai.knowledge.min-keyword-coverage:0.66}}")
    private double minKeywordCoverage;

    /** 是否开启知识库入库任务，默认关闭，避免启动时自动扫描文档。 */
    @Value("${AI_KB_INGEST_ENABLED:${app.ai.knowledge.ingest.enabled:false}}")
    private boolean ingestEnabled;

    /** 知识库入库文档所在目录；为空表示未配置。 */
    @Value("${AI_KB_INGEST_DIR:${app.ai.knowledge.ingest.dir:}}")
    private String ingestDir;

    /** 入库文档默认关联的届次 ID（字符串形式）；为空表示不绑定届次。 */
    @Value("${AI_KB_INGEST_EDITION_ID:${app.ai.knowledge.ingest.edition-id:}}")
    private String ingestEditionId;

    /** 单用户每分钟 AI 问答次数上限。 */
    @Value("${AI_LIMIT_PER_MINUTE:${app.ai.limit.per-minute:20}}")
    private int perMinute;

    /** 单用户每日 AI 问答次数上限。 */
    @Value("${AI_LIMIT_PER_DAY:${app.ai.limit.per-day:200}}")
    private int perDay;

    /** 全局同时在执行的 AI 问答并发上限。 */
    @Value("${AI_GLOBAL_CONCURRENCY:${app.ai.limit.global-concurrency:4}}")
    private int globalConcurrency;

    /** 请求在队列中等待执行的最长时间，超时后由 SSE 服务降级。 */
    @Value("${AI_QUEUE_TIMEOUT:${app.ai.limit.queue-timeout:15s}}")
    private Duration queueTimeout;

    /** 当前启用的提示词模板版本号，写入调用日志用于追溯。 */
    @Value("${AI_PROMPT_VERSION:v5}")
    private String promptVersion;

    /** Elasticsearch 服务地址，优先读取 AI_ES_URI，其次复用搜索模块配置，默认本机 9200。 */
    @Value("${AI_ES_URI:${SEARCH_ELASTICSEARCH_URIS:http://127.0.0.1:9200}}")
    private String elasticsearchUri;
}
