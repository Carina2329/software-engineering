package com.campus.contest.module.system.service.impl;

import com.campus.contest.module.system.service.DictionaryQueryService.DictionaryItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DictionaryQueryServiceImplTest {

    @Mock
    private DictionarySnapshotCache dictionarySnapshotCache;

    private DictionaryQueryServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new DictionaryQueryServiceImpl(dictionarySnapshotCache);
    }

    @Test
    @DisplayName("按字典编码返回启用项并保留配置顺序")
    void listsEnabledItemsInSnapshotOrder() {
        when(dictionarySnapshotCache.getSnapshot("CN_PROVINCE")).thenReturn(
                new DictionarySnapshot(
                        true,
                        List.of(
                                new DictionaryItem("101", "510000", "四川省", 1),
                                new DictionaryItem("102", "430000", "湖南省", 2)
                        ),
                        Map.of()
                )
        );

        List<DictionaryItem> items = service.listEnabledItems(" CN_PROVINCE ");

        assertThat(items).containsExactly(
                new DictionaryItem("101", "510000", "四川省", 1),
                new DictionaryItem("102", "430000", "湖南省", 2)
        );
    }

    @Test
    @DisplayName("编码归属和启用名称只使用启用项")
    void resolvesEnabledValueAndName() {
        when(dictionarySnapshotCache.getSnapshot("CN_PROVINCE")).thenReturn(
                new DictionarySnapshot(
                        true,
                        List.of(new DictionaryItem("101", "510000", "四川省", 1)),
                        Map.of("510000", "四川省")
                )
        );

        assertThat(service.containsEnabledValue("CN_PROVINCE", " 510000 ")).isTrue();
        assertThat(service.findEnabledName("CN_PROVINCE", "510000")).contains("四川省");
        assertThat(service.containsEnabledValue("CN_PROVINCE", "990000")).isFalse();
        assertThat(service.findEnabledName("CN_PROVINCE", "990000")).isEmpty();
    }

    @Test
    @DisplayName("已停用分类仍能返回历史显示名称")
    void keepsDisplayNameForDisabledHistoricalValue() {
        Map<String, String> displayNames = new LinkedHashMap<>();
        displayNames.put("AI", "人工智能");
        displayNames.put("LEGACY", "历史停用分类");
        when(dictionarySnapshotCache.getSnapshot("CONTEST_CATEGORY")).thenReturn(
                new DictionarySnapshot(
                        true,
                        List.of(new DictionaryItem("201", "AI", "人工智能", 1)),
                        displayNames
                )
        );

        assertThat(service.containsEnabledValue("CONTEST_CATEGORY", "LEGACY")).isFalse();
        assertThat(service.findEnabledName("CONTEST_CATEGORY", "LEGACY")).isEmpty();
        assertThat(service.findDisplayName("CONTEST_CATEGORY", " LEGACY "))
                .contains("历史停用分类");
        assertThat(service.listDisplayNames("CONTEST_CATEGORY"))
                .containsExactlyEntriesOf(displayNames);
    }

    @Test
    @DisplayName("字典存在但没有启用项时仍可读取停用项名称")
    void returnsHistoricalNamesWhenDictionaryExistsWithoutEnabledItems() {
        when(dictionarySnapshotCache.getSnapshot("CONTEST_CATEGORY")).thenReturn(
                new DictionarySnapshot(
                        true,
                        List.of(),
                        Map.of("LEGACY", "历史停用分类")
                )
        );

        assertThat(service.listEnabledItems("CONTEST_CATEGORY")).isEmpty();
        assertThat(service.containsEnabledValue("CONTEST_CATEGORY", "LEGACY")).isFalse();
        assertThat(service.findDisplayName("CONTEST_CATEGORY", "LEGACY"))
                .contains("历史停用分类");
        assertThat(service.listDisplayNames("CONTEST_CATEGORY"))
                .containsExactly(Map.entry("LEGACY", "历史停用分类"));
    }

    @Test
    @DisplayName("字典类型不存在时所有查询返回原空结果")
    void returnsEmptyResultsForMissingDictionary() {
        when(dictionarySnapshotCache.getSnapshot("UNKNOWN")).thenReturn(DictionarySnapshot.missing());

        assertThat(service.listEnabledItems("UNKNOWN")).isEmpty();
        assertThat(service.containsEnabledValue("UNKNOWN", "510000")).isFalse();
        assertThat(service.findEnabledName("UNKNOWN", "510000")).isEqualTo(Optional.empty());
        assertThat(service.findDisplayName("UNKNOWN", "510000")).isEqualTo(Optional.empty());
        assertThat(service.listDisplayNames("UNKNOWN")).isEmpty();
    }

    @Test
    @DisplayName("空编码或空值不读取缓存快照")
    void blankInputsDoNotLoadSnapshot() {
        assertThat(service.listEnabledItems("  ")).isEmpty();
        assertThat(service.containsEnabledValue("CN_PROVINCE", " ")).isFalse();
        assertThat(service.findEnabledName("CN_PROVINCE", null)).isEmpty();
        assertThat(service.findDisplayName("CN_PROVINCE", "")).isEmpty();
        assertThat(service.listDisplayNames("\t")).isEmpty();

        verifyNoInteractions(dictionarySnapshotCache);
    }
}
