package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 发布届次的请求体；发布是不可逆的状态迁移，因此携带 version 防止并发误发布。 */
@Data
public class EditionPublishRequest {

    /** 客户端看到的届次版本号。 */
    @NotNull
    @JsonProperty("version")
    private Integer version;
}
