package com.campus.contest.module.recommendation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * EP-100 的客户端请求体。
 *
 * <p>客户端只提交最小且可信度要求较低的信息。{@code event_id} 用于同一次浏览的
 * 幂等识别，{@code contest_id} 用于服务端重新查询竞赛分类和可见性；
 * {@code client_ts} 只作为客户端参考时间。真正进入 Flink 事件时间的
 * {@code occurred_at} 由服务端生成，避免依赖客户端时钟。</p>
 */
@Data
public class ContestDetailViewedRequest {

    /** 同一次逻辑浏览在重试时应复用的事件 ID，不是数据库记录主键。 */
    @NotBlank
    @Size(max = 64)
    @JsonProperty("event_id")
    private String eventId;

    /** 被浏览的竞赛系列 ID；具体届次身份由服务端从详情请求上下文确认。 */
    @NotBlank
    @Size(max = 32)
    @JsonProperty("contest_id")
    private String contestId;

    /** 可选的客户端参考时间，不参与服务端事件时间作为唯一事实来源。 */
    @Size(max = 64)
    @JsonProperty("client_ts")
    private String clientTs;
}
