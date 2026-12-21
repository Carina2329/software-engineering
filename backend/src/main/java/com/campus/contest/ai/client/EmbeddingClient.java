package com.campus.contest.ai.client;

import java.util.List;

/**
 * Embedding 客户端抽象。v1 通过 OpenAI 兼容 /v1/embeddings 调用 BGE-M3。
 */
public interface EmbeddingClient {

    /**
     * 批量计算文本向量。
     *
     * <p>返回列表与入参 texts 顺序一一对应；入参为空时返回空列表。
     * 服务不可用或响应结构异常时抛出 AI 服务不可用异常（错误码 50001）。</p>
     *
     * @param texts 待向量化的文本列表
     * @return 与输入顺序一致的向量列表
     */
    List<float[]> embed(List<String> texts);
}
