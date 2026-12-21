package com.campus.contest.module.team.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 资格名单批量维护请求；items 最多 200 条，且逐项触发 Bean Validation 校验。
 */
@Data
public class EntryGrantBatchRequest {

    @Valid
    @NotEmpty
    @Size(max = 200)
    @JsonProperty("items")
    private List<EntryGrantBatchItem> items;
}
