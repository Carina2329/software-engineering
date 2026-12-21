package com.campus.contest.ai.guard;

/**
 * 模型结构化回答解析失败异常。
 *
 * <p>由 {@link ModelAnswerParser} 在响应为空、非法 JSON、segments 缺失或
 * 关键字段不符合协议时抛出，调用方据此触发修复重试或降级回答。</p>
 */
public class ModelAnswerParseException extends RuntimeException {

    /**
     * 仅携带失败原因描述。
     */
    public ModelAnswerParseException(String message) {
        super(message);
    }

    /**
     * 携带失败原因与底层异常（如 JSON 解析异常）。
     */
    public ModelAnswerParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
