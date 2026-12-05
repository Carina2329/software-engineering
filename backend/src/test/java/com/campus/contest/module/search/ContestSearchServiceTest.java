package com.campus.contest.module.search;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.search.gateway.ContestSearchGateway;
import com.campus.contest.module.search.gateway.ContestSearchGateway.MatchedEdition;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SearchHit;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SearchPage;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SuggestCandidate;
import com.campus.contest.module.search.service.ContestSearchService;
import com.campus.contest.module.search.vo.HighlightSegmentVO;
import com.campus.contest.module.search.vo.SearchResultVO;
import com.campus.contest.module.search.vo.SearchSuggestItemVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContestSearchServiceTest {

    @Mock
    private ContestSearchGateway searchGateway;
    @Mock
    private ContestAuthorizationService contestAuthorizationService;

    private ContestSearchService service;
    private ContestAccessCriteria criteria;

    @BeforeEach
    void setUp() {
        service = new ContestSearchService(searchGateway, contestAuthorizationService);
        criteria = new ContestAccessCriteria();
        criteria.setManager(false);
        criteria.setViewerSchoolId(12L);
        criteria.setViewerProvinceCode(510000L);
        criteria.setEventIds(List.of(2003L));
    }

    @Test
    @DisplayName("EP-109 关键词少于 2 个字符返回 400")
    void suggestRejectsShortKeyword() {
        assertThatThrownBy(() -> service.suggest("数", null))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        verify(searchGateway, never()).suggest(any(), anyInt());
    }

    @Test
    @DisplayName("EP-109 limit 超出 1-8 返回 400")
    void suggestRejectsIllegalLimit() {
        assertThatThrownBy(() -> service.suggest("数学建模", 9))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("EP-109 超量生成候选、二次过滤、按 type+business_id 去重并保留 EDITION 的 contest_name")
    void suggestFiltersAndDeduplicates() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(searchGateway.suggest(eq("数学建模"), anyInt())).thenReturn(List.of(
                new SuggestCandidate("CONTEST", "1001", "全国大学生数学建模竞赛", null, 9.0),
                new SuggestCandidate("EDITION", "2001", "2026 年数学建模竞赛", "全国大学生数学建模竞赛", 8.5),
                new SuggestCandidate("CONTEST", "1002", "全国大学生数学建模竞赛", null, 5.0),
                new SuggestCandidate("EDITION", "2002", "2026 年数学建模竞赛", "省级数学建模竞赛", 4.0),
                new SuggestCandidate("CONTEST", "9999", "不可见竞赛", null, 30.0),
                new SuggestCandidate("EDITION", "2001", "2026 年数学建模竞赛", "全国大学生数学建模竞赛", 1.0)
        ));
        when(searchGateway.filterVisibleContests(anyList(), any()))
                .thenReturn(List.of("1001", "1002"));
        when(searchGateway.filterVisibleEditions(anyList(), any()))
                .thenReturn(List.of("2001", "2002"));

        List<SearchSuggestItemVO> items = service.suggest("  数学建模  ", 8).items();

        assertThat(items).extracting(SearchSuggestItemVO::type)
                .containsExactly("CONTEST", "EDITION", "EDITION");
        assertThat(items).extracting(SearchSuggestItemVO::businessId)
                .containsExactly("1001", "2001", "2002");
        assertThat(items.get(0).text()).isEqualTo("全国大学生数学建模竞赛");
        assertThat(items.get(1).contestName()).isEqualTo("全国大学生数学建模竞赛");
        assertThat(items.get(2).contestName()).isEqualTo("省级数学建模竞赛");
        assertThat(items).extracting(SearchSuggestItemVO::businessId).doesNotContain("9999");
    }

    @Test
    @DisplayName("EP-109 候选数量大于返回上限，且最多返回 8 条")
    void suggestOverFetchesAndCapsAtEight() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        List<SuggestCandidate> candidates = new ArrayList<>();
        for (int index = 1; index <= 12; index++) {
            candidates.add(new SuggestCandidate(
                    "CONTEST", String.valueOf(index), "竞赛" + index, null, 10 - index));
        }
        when(searchGateway.suggest(eq("竞赛"), anyInt())).thenReturn(candidates);
        when(searchGateway.filterVisibleContests(anyList(), any()))
                .thenReturn(candidates.stream().map(SuggestCandidate::businessId).toList());
        when(searchGateway.filterVisibleEditions(anyList(), any())).thenReturn(List.of());

        List<SearchSuggestItemVO> items = service.suggest("竞赛", 8).items();

        assertThat(items).hasSize(8);
        ArgumentCaptor<Integer> sizeCaptor = ArgumentCaptor.forClass(Integer.class);
        verify(searchGateway).suggest(eq("竞赛"), sizeCaptor.capture());
        assertThat(sizeCaptor.getValue()).isGreaterThan(8);
    }

    @Test
    @DisplayName("EP-110 size 超出 1-50 返回 400")
    void searchRejectsIllegalSize() {
        assertThatThrownBy(() -> service.search("数学建模", null, null, 51, null))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("EP-110 search_after 结构非法返回 400")
    void searchRejectsMalformedSearchAfter() {
        assertThatThrownBy(() -> service.search("数学建模", null, null, 20, List.of("12.34")))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        assertThatThrownBy(() -> service.search("数学建模", null, null, 20, List.of("abc", "2001")))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("EP-110 多取一条判断下一页，并返回 _score 与 edition_id 组成的游标")
    void searchReturnsNextCursorWhenMoreResultsExist() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(searchGateway.search(any(), any())).thenReturn(new SearchPage(List.of(
                hit("2001", "1001", 3.2),
                hit("2002", "1002", 2.5),
                hit("2003", "1003", 1.1)
        )));

        SearchResultVO result = service.search("数学建模", "national", null, 2, null);

        assertThat(result.items()).hasSize(2);
        assertThat(result.nextSearchAfter()).isEqualTo(List.of(2.5d, "2002"));
        ArgumentCaptor<ContestSearchGateway.SearchRequestView> captor =
                ArgumentCaptor.forClass(ContestSearchGateway.SearchRequestView.class);
        verify(searchGateway).search(captor.capture(), eq(criteria));
        assertThat(captor.getValue().level()).isEqualTo("NATIONAL");
        assertThat(captor.getValue().size()).isEqualTo(2);
    }

    @Test
    @DisplayName("EP-110 最后一页可以有数据，但 next_search_after 必须为 null")
    void lastPageReturnsNullCursor() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(searchGateway.search(any(), any())).thenReturn(new SearchPage(List.of(
                hit("2001", "1001", 3.2),
                hit("2002", "1002", 2.5)
        )));

        SearchResultVO result = service.search("数学建模", null, null, 2, List.of("4.0", "2000"));

        assertThat(result.items()).hasSize(2);
        assertThat(result.nextSearchAfter()).isNull();
    }

    @Test
    @DisplayName("EP-110 空结果返回空数组与 null 游标")
    void emptyResultReturnsEmptyPage() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(searchGateway.search(any(), any())).thenReturn(new SearchPage(List.of()));

        SearchResultVO result = service.search("数学建模", null, null, null, null);

        assertThat(result.items()).isEmpty();
        assertThat(result.nextSearchAfter()).isNull();
    }

    @Test
    @DisplayName("EP-110 高亮只返回结构化片段，不返回 HTML 标记")
    void highlightsAreStructuredSegments() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        SearchHit hit = new SearchHit(
                "2001", "1001", "全国大学生数学建模竞赛", "2026 年数学建模竞赛",
                "MATH_MODELING", "数学建模类", "中国工业与应用数学学会", "NATIONAL", "REGISTERING",
                3.2,
                List.of(new MatchedEdition("2001", "2026 年数学建模竞赛")),
                Map.of(
                        "contest_name", List.of("全国大学生\u0001数学建模\u0002竞赛"),
                        "intro", List.of("面向高校学生的\u0001数学建模\u0002实践竞赛。")
                )
        );
        when(searchGateway.search(any(), any())).thenReturn(new SearchPage(List.of(hit)));

        SearchResultVO result = service.search("数学建模", null, null, 20, null);

        var highlights = result.items().get(0).highlights();
        assertThat(highlights.contestName()).containsExactly(
                new HighlightSegmentVO("全国大学生", false),
                new HighlightSegmentVO("数学建模", true),
                new HighlightSegmentVO("竞赛", false)
        );
        assertThat(highlights.editionName()).isEmpty();
        assertThat(highlights.intro()).extracting(HighlightSegmentVO::highlighted)
                .containsExactly(false, true, false);
        assertThat(result.items().get(0).matchedEditions()).hasSize(1);
    }

    @Test
    @DisplayName("EP-110 同页按 contest_id 聚合，matched_editions 去重后最多 10 条")
    void matchedEditionsAreDeduplicatedAndLimited() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        List<SearchHit> hits = new ArrayList<>();
        for (int index = 1; index <= 12; index++) {
            hits.add(hit("20" + index, "1001", 1.0));
        }
        hits.add(hit("201", "1001", 1.0));
        when(searchGateway.search(any(), any())).thenReturn(new SearchPage(hits));

        SearchResultVO result = service.search("竞赛", null, null, 20, null);

        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0).matchedEditions()).hasSize(10);
        assertThat(result.items().get(0).matchedEditions()).extracting("editionId")
                .doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("EP-110 同页同一竞赛的多个届次只生成一张卡，游标取原始最后一条")
    void groupsSameContestWithinPageAndUsesRawCursor() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(searchGateway.search(any(), any())).thenReturn(new SearchPage(List.of(
                hit("2001", "1001", 3.2),
                hit("2002", "1001", 2.5),
                hit("2003", "1002", 1.1)
        )));

        SearchResultVO result = service.search("数学建模", null, null, 20, null);

        assertThat(result.items()).hasSize(2);
        assertThat(result.items().get(0).contestId()).isEqualTo("1001");
        assertThat(result.items().get(0).matchedEditions()).extracting("editionId")
                .containsExactly("2001", "2002");
        assertThat(result.items().get(1).matchedEditions()).hasSize(1);

        when(searchGateway.search(any(), any())).thenReturn(new SearchPage(List.of(
                hit("2001", "1001", 3.2),
                hit("2002", "1001", 2.5)
        )));
        SearchResultVO firstPage = service.search("数学建模", null, null, 1, null);
        assertThat(firstPage.items()).hasSize(1);
        assertThat(firstPage.nextSearchAfter()).isEqualTo(List.of(3.2d, "2001"));
    }

    @Test
    @DisplayName("EP-109 completion 不足时用安全 fallback 补足，completion 结果在前")
    void suggestFallsBackWhenCompletionIsInsufficient() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(searchGateway.suggest(eq("数学建模"), anyInt())).thenReturn(List.of(
                new SuggestCandidate("CONTEST", "1001", "全国大学生数学建模竞赛", null, 10d)
        ));
        when(searchGateway.fallbackSuggest(eq("数学建模"), anyInt(), eq(criteria))).thenReturn(List.of(
                new SuggestCandidate("CONTEST", "1001", "全国大学生数学建模竞赛", null, 9d),
                new SuggestCandidate("EDITION", "2001", "2026 年数学建模竞赛", "全国大学生数学建模竞赛", 8d)
        ));
        when(searchGateway.filterVisibleContests(anyList(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(searchGateway.filterVisibleEditions(anyList(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));

        List<SearchSuggestItemVO> items = service.suggest("数学建模", 8).items();

        assertThat(items).extracting(SearchSuggestItemVO::type).containsExactly("CONTEST", "EDITION");
        assertThat(items).extracting(SearchSuggestItemVO::businessId).containsExactly("1001", "2001");
        assertThat(items.get(1).contestName()).isNotBlank();
        verify(searchGateway).fallbackSuggest(eq("数学建模"), anyInt(), eq(criteria));
    }

    @Test
    @DisplayName("EP-109 fallback 结果仍经过同一安全过滤器")
    void fallbackResultsAreSecurityFiltered() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(searchGateway.suggest(eq("数学建模"), anyInt())).thenReturn(List.of());
        when(searchGateway.fallbackSuggest(eq("数学建模"), anyInt(), eq(criteria))).thenReturn(List.of(
                new SuggestCandidate("EDITION", "9999", "不可见届次", "竞赛", 8d)
        ));
        when(searchGateway.filterVisibleContests(anyList(), any())).thenReturn(List.of());
        when(searchGateway.filterVisibleEditions(anyList(), any())).thenReturn(List.of());

        List<SearchSuggestItemVO> items = service.suggest("数学建模", 8).items();

        assertThat(items).isEmpty();
        verify(searchGateway).filterVisibleEditions(eq(List.of("9999")), eq(criteria));
    }

    @Test
    @DisplayName("EP-110 Elasticsearch 故障沿用统一可重试错误码 50000")
    void searchPropagatesDependencyFailure() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(searchGateway.search(any(), any())).thenThrow(new BizException(
                ErrorCode.INTERNAL_ERROR.getCode(),
                ErrorCode.INTERNAL_ERROR.getMessage()
        ));

        assertThatThrownBy(() -> service.search("数学建模", null, null, 20, null))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INTERNAL_ERROR.getCode()));
    }

    @Test
    @DisplayName("EP-109 不同竞赛下同名届次各自保留，不被文本级去重合并")
    void sameEditionNameAcrossContestsIsKept() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(searchGateway.suggest(eq("数学建模"), anyInt())).thenReturn(List.of(
                new SuggestCandidate("EDITION", "2001", "2026 年数学建模竞赛", "全国大学生数学建模竞赛", 9.0),
                new SuggestCandidate("EDITION", "2101", "2026 年数学建模竞赛", "华东地区数学建模邀请赛", 8.0)
        ));
        when(searchGateway.filterVisibleContests(anyList(), any())).thenReturn(List.of());
        when(searchGateway.filterVisibleEditions(anyList(), any())).thenReturn(List.of("2001", "2101"));

        List<SearchSuggestItemVO> items = service.suggest("数学建模", 8).items();

        assertThat(items).hasSize(2);
        assertThat(items).extracting(SearchSuggestItemVO::businessId)
                .containsExactly("2001", "2101");
        assertThat(items).extracting(SearchSuggestItemVO::text)
                .containsOnly("2026 年数学建模竞赛");
        assertThat(items).extracting(SearchSuggestItemVO::contestName)
                .containsExactly("全国大学生数学建模竞赛", "华东地区数学建模邀请赛");
    }

    @Test
    @DisplayName("EP-109 同一竞赛多字段命中只返回一条，且保留最高评分")
    void sameContestMultipleHitsCollapseToOne() {
        when(contestAuthorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(searchGateway.suggest(eq("数学建模"), anyInt())).thenReturn(List.of(
                new SuggestCandidate("CONTEST", "1001", "全国大学生数学建模竞赛", null, 3.0),
                new SuggestCandidate("CONTEST", "1001", "全国大学生数学建模竞赛", null, 9.0),
                new SuggestCandidate("CONTEST", "1001", "数学建模竞赛", null, 7.0)
        ));
        when(searchGateway.filterVisibleContests(anyList(), any()))
                .thenReturn(List.of("1001"));
        when(searchGateway.filterVisibleEditions(anyList(), any())).thenReturn(List.of());

        List<SearchSuggestItemVO> items = service.suggest("数学建模", 8).items();

        assertThat(items).hasSize(1);
        assertThat(items.get(0).businessId()).isEqualTo("1001");
        assertThat(items.get(0).text()).isEqualTo("全国大学生数学建模竞赛");
    }

    @Test
    @DisplayName("EP-109 q 为空或 null 返回 400")
    void suggestRejectsBlankKeyword() {
        assertThatThrownBy(() -> service.suggest(null, null))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        assertThatThrownBy(() -> service.suggest("   ", null))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("EP-109 limit 为 0 或负数返回 400")
    void suggestRejectsNonPositiveLimit() {
        assertThatThrownBy(() -> service.suggest("数学建模", 0))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        assertThatThrownBy(() -> service.suggest("数学建模", -1))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("EP-110 size 为 0 返回 400")
    void searchRejectsNonPositiveSize() {
        assertThatThrownBy(() -> service.search("数学建模", null, null, 0, null))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("EP-110 level 非枚举值返回 400")
    void searchRejectsUnknownLevel() {
        assertThatThrownBy(() -> service.search("数学建模", "COUNTRY", null, 20, null))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("EP-110 search_after 含 NaN、Infinity 或空串返回 400")
    void searchRejectsInvalidCursorValues() {
        assertThatThrownBy(() -> service.search("数学建模", null, null, 20, List.of("NaN", "2001")))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        assertThatThrownBy(() -> service.search("数学建模", null, null, 20, List.of("Infinity", "2001")))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        assertThatThrownBy(() -> service.search("数学建模", null, null, 20, List.of("12.3", " ")))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        assertThatThrownBy(() -> service.search("数学建模", null, null, 20, List.of("1", "2", "3")))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    private SearchHit hit(String editionId, String contestId, double score) {
        return new SearchHit(
                editionId, contestId, "竞赛" + contestId, "届次" + editionId,
                "MATH_MODELING", "数学建模类", "主办方", "NATIONAL", "REGISTERING",
                score,
                List.of(new MatchedEdition(editionId, "届次" + editionId)),
                Map.of()
        );
    }
}
