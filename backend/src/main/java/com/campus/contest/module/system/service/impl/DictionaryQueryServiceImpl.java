package com.campus.contest.module.system.service.impl;

import com.campus.contest.module.system.service.DictionaryQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class DictionaryQueryServiceImpl implements DictionaryQueryService {

    private final DictionarySnapshotCache dictionarySnapshotCache;

    @Override
    public List<DictionaryItem> listEnabledItems(String dictCode) {
        DictionarySnapshot snapshot = snapshot(dictCode);
        return snapshot.enabledItems();
    }

    @Override
    public boolean containsEnabledValue(String dictCode, String itemValue) {
        String normalizedValue = normalize(itemValue);
        return normalizedValue != null
                && findEnabledItem(snapshot(dictCode), normalizedValue).isPresent();
    }

    @Override
    public Optional<String> findEnabledName(String dictCode, String itemValue) {
        String normalizedValue = normalize(itemValue);
        if (normalizedValue == null) {
            return Optional.empty();
        }
        return findEnabledItem(snapshot(dictCode), normalizedValue)
                .map(DictionaryItem::name);
    }

    @Override
    public Optional<String> findDisplayName(String dictCode, String itemValue) {
        String normalizedValue = normalize(itemValue);
        if (normalizedValue == null) {
            return Optional.empty();
        }
        DictionarySnapshot snapshot = snapshot(dictCode);
        return snapshot.exists()
                ? Optional.ofNullable(snapshot.displayNames().get(normalizedValue))
                : Optional.empty();
    }

    @Override
    public Map<String, String> listDisplayNames(String dictCode) {
        DictionarySnapshot snapshot = snapshot(dictCode);
        return snapshot.exists()
                ? new LinkedHashMap<>(snapshot.displayNames())
                : Map.of();
    }

    private DictionarySnapshot snapshot(String dictCode) {
        String normalizedCode = normalize(dictCode);
        return normalizedCode == null
                ? DictionarySnapshot.missing()
                : dictionarySnapshotCache.getSnapshot(normalizedCode);
    }

    private Optional<DictionaryItem> findEnabledItem(
            DictionarySnapshot snapshot,
            String normalizedValue
    ) {
        if (!snapshot.exists()) {
            return Optional.empty();
        }
        return snapshot.enabledItems().stream()
                .filter(item -> normalizedValue.equals(item.code()))
                .findFirst();
    }

    private String normalize(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
