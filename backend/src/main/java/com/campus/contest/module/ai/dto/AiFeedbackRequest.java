package com.campus.contest.module.ai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * AI 回答反馈接口的请求体。
 *
 * <p>忽略未知字段以兼容前端扩展，具体取值合法性由反馈服务校验。</p>
 *
 * @param rating 反馈评价，服务层会 trim 并转大写后校验为 UP 或 DOWN
 * @param reason 可选文字说明，落库前由服务层脱敏并截断到最大长度
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AiFeedbackRequest(
        String rating,
        String reason
) {
}
