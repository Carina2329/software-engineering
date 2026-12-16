package com.campus.contest.ai.client;

import java.util.List;

/**
 * Embedding 客户端抽象。v1 通过 OpenAI 兼容 /v1/embeddings 调用 BGE-M3。
 */
public interface EmbeddingClient {

    List<float[]> embed(List<String> texts);
}
