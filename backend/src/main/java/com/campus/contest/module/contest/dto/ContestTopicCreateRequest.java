package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 在一个赛道内新增固定赛题的请求体。 */
@Data
public class ContestTopicCreateRequest {

    /** 题目标识编码，同一赛道内应对应唯一业务键。 */
    @NotBlank
    @Size(max = 32)
    @JsonProperty("topic_code")
    private String topicCode;

    /** 题目标题，必填。 */
    @NotBlank
    @Size(max = 128)
    @JsonProperty("topic_name")
    private String topicName;

    /** 题目说明，可选。 */
    @Size(max = 512)
    @JsonProperty("topic_description")
    private String topicDescription;

    /** 列表展示顺序，数字越小越靠前。 */
    @Min(0)
    @JsonProperty("sort_order")
    private Integer sortOrder;
}
