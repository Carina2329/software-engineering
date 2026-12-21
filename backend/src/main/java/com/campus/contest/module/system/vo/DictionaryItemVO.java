package com.campus.contest.module.system.vo;

import com.campus.contest.module.system.service.DictionaryQueryService.DictionaryItem;
import com.fasterxml.jackson.annotation.JsonProperty;

public record DictionaryItemVO(
        String label,
        String value,
        @JsonProperty("sort_no") Integer sortNo
) {
    public static DictionaryItemVO from(DictionaryItem item) {
        return new DictionaryItemVO(item.name(), item.code(), item.sortNo());
    }
}
