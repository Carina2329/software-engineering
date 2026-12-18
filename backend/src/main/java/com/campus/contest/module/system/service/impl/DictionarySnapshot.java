package com.campus.contest.module.system.service.impl;

import com.campus.contest.module.system.service.DictionaryQueryService.DictionaryItem;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 字典查询使用的只读快照，同时保留启用项和历史显示名称。
 */
public record DictionarySnapshot(
        boolean exists,
        List<DictionaryItem> enabledItems,
        Map<String, String> displayNames
) {

    public DictionarySnapshot {
        enabledItems = enabledItems == null ? List.of() : List.copyOf(enabledItems);
        displayNames = displayNames == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(displayNames));
    }

    public static DictionarySnapshot missing() {
        return new DictionarySnapshot(false, List.of(), Map.of());
    }
}
