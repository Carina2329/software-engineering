package com.campus.contest.module.search.service;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.search.gateway.ContestSearchGateway;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SearchHit;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SearchPage;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SearchRequestView;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SuggestCandidate;
import com.campus.contest.module.search.vo.HighlightSegmentVO;
import com.campus.contest.module.search.vo.MatchedEditionVO;
import com.campus.contest.module.search.vo.SearchHighlightsVO;
import com.campus.contest.module.search.vo.SearchItemVO;
import com.campus.contest.module.search.vo.SearchResultVO;
import com.campus.contest.module.search.vo.SearchSuggestItemVO;
import com.campus.contest.module.search.vo.SearchSuggestVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * EP-109 联想与 EP-110 正式检索的共用服务。
 *
 * 两个接口都先通过 ContestAuthorizationService 取统一访问条件，
 * 再交给同一个安全过滤器执行过滤，避免两套权限判断。
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ContestSearchService {

    public static final String TYPE_CONTEST = "CONTEST";
    public static final String TYPE_EDITION = "EDITION";

    private static final int MIN_KEYWORD_LENGTH = 2;
    private static final int SUGGEST_DEFAULT_LIMIT = 8;
    private static final int SUGGEST_MAX_LIMIT = 8;
    private static final int SUGGEST_MIN_CANDIDATES = 20;
    private static final int SUGGEST_OVER_FETCH_FACTOR = 4;
    private static final int SEARCH_DEFAULT_SIZE = 20;
    private static final int SEARCH_MAX_SIZE = 50;
    private static final int MATCHED_EDITION_LIMIT = 10;
    private static final Set<String> SUPPORTED_LEVELS = Set.of("SCHOOL", "PROVINCE", "NATIONAL");

    private static final char HIGHLIGHT_START = '\u0001';
    private static final char HIGHLIGHT_END = '\u0002';

    private final ContestSearchGateway searchGateway;
    private final ContestAuthorizationService contestAuthorizationService;

    public SearchSuggestVO suggest(String query, Integer limit) {
        String keyword = requireKeyword(query);
        int finalLimit = suggestLimit(limit);
        ContestAccessCriteria criteria = contestAuthorizationService.currentAccessCriteria();
        int candidateSize = Math.max(finalLimit * SUGGEST_OVER_FETCH_FACTOR, SUGGEST_MIN_CANDIDATES);
        List<SuggestCandidate> completionCandidates = searchGateway.suggest(keyword, candidateSize);
        List<SearchSuggestItemVO> items = assembleSuggestions(completionCandidates, criteria, finalLimit);
        if (items.size() >= finalLimit) {
            return new SearchSuggestVO(items);
        }
        // completion 优先；不足 limit 时用同一安全过滤器做全文 fallback，结果排在后面。
        List<SuggestCandidate> fallbackCandidates = searchGateway.fallbackSuggest(
                keyword,
                candidateSize,
                criteria
        );
        List<SuggestCandidate> merged = mergeCandidates(completionCandidates, fallbackCandidates);
        return new SearchSuggestVO(assembleSuggestions(merged, criteria, finalLimit));
    }

    private List<SuggestCandidate> mergeCandidates(
            List<SuggestCandidate> primary,
            List<SuggestCandidate> secondary
    ) {
        Map<String, SuggestCandidate> unique = new LinkedHashMap<>();
        for (List<SuggestCandidate> source : List.of(primary, secondary)) {
            if (source == null) {
                continue;
            }
            for (SuggestCandidate candidate : source) {
                unique.putIfAbsent(candidate.type() + "#" + candidate.businessId(), candidate);
            }
        }
        return new ArrayList<>(unique.values());
    }

    public SearchResultVO search(
            String query,
            String level,
            String category,
            Integer size,
            List<String> searchAfter
    ) {
        String keyword = requireKeyword(query);
        int finalSize = searchSize(size);
        String finalLevel = normalizeLevel(level);
        String finalCategory = trimToNull(category);
        List<Object> cursor = normalizeSearchAfter(searchAfter);
        ContestAccessCriteria criteria = contestAuthorizationService.currentAccessCriteria();

        SearchPage page = searchGateway.search(
                new SearchRequestView(keyword, finalLevel, finalCategory, finalSize, cursor),
                criteria
        );
        List<SearchHit> hits = page.hits() == null ? List.of() : page.hits();
        boolean hasMore = hits.size() > finalSize;
        List<SearchHit> visibleHits = hasMore ? hits.subList(0, finalSize) : hits;

        // 取消 collapse 后按当前页 contest_id 聚合，减少同页重复；
        // 跨页重复由前端维护 seenContestIds 处理。
        Map<String, List<SearchHit>> groupedByContest = new LinkedHashMap<>();
        for (SearchHit hit : visibleHits) {
            groupedByContest.computeIfAbsent(hit.contestId(), key -> new ArrayList<>()).add(hit);
        }
        List<SearchItemVO> items = new ArrayList<>();
        for (List<SearchHit> group : groupedByContest.values()) {
            SearchHit hit = group.get(0);
            items.add(new SearchItemVO(
                    hit.contestId(),
                    hit.contestName(),
                    hit.editionName(),
                    hit.category(),
                    hit.categoryName(),
                    hit.organizer(),
                    hit.level(),
                    hit.status(),
                    matchedEditions(group),
                    highlights(hit.highlightFragments())
            ));
        }
        return new SearchResultVO(items, nextSearchAfter(hasMore, visibleHits));
    }

    private List<SearchSuggestItemVO> assembleSuggestions(
            List<SuggestCandidate> candidates,
            ContestAccessCriteria criteria,
            int limit
    ) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        List<String> contestIds = new ArrayList<>();
        List<String> editionIds = new ArrayList<>();
        for (SuggestCandidate candidate : candidates) {
            if (TYPE_CONTEST.equals(candidate.type())) {
                if (!contestIds.contains(candidate.businessId())) {
                    contestIds.add(candidate.businessId());
                }
            } else if (TYPE_EDITION.equals(candidate.type())) {
                if (!editionIds.contains(candidate.businessId())) {
                    editionIds.add(candidate.businessId());
                }
            }
        }
        Set<String> visibleContests = new HashSet<>(
                searchGateway.filterVisibleContests(contestIds, criteria)
        );
        Set<String> visibleEditions = new HashSet<>(
                searchGateway.filterVisibleEditions(editionIds, criteria)
        );

        Map<String, SuggestCandidate> contestWinnerByText = contestWinnerByText(
                candidates,
                visibleContests
        );
        Map<String, SuggestCandidate> contestBestByBusiness = contestBestByBusiness(
                candidates,
                visibleContests
        );
        Set<String> emittedContestTexts = new HashSet<>();
        Set<String> emittedEditionIds = new HashSet<>();
        List<SearchSuggestItemVO> items = new ArrayList<>();
        for (SuggestCandidate candidate : candidates) {
            if (items.size() >= limit) {
                break;
            }
            if (TYPE_CONTEST.equals(candidate.type())) {
                if (!visibleContests.contains(candidate.businessId())) {
                    continue;
                }
                String normalizedText = normalizeText(candidate.text());
                SuggestCandidate winner = contestWinnerByText.get(normalizedText);
                if (winner == null || !winner.businessId().equals(candidate.businessId())) {
                    continue;
                }
                // 同一竞赛可能命中多个联想文本，只保留评分最高的那条文本。
                if (contestBestByBusiness.get(candidate.businessId()) != candidate) {
                    continue;
                }
                if (!emittedContestTexts.add(normalizedText)) {
                    continue;
                }
                items.add(new SearchSuggestItemVO(
                        TYPE_CONTEST,
                        candidate.businessId(),
                        candidate.text(),
                        null
                ));
            } else if (TYPE_EDITION.equals(candidate.type())) {
                if (!visibleEditions.contains(candidate.businessId())) {
                    continue;
                }
                if (!emittedEditionIds.add(candidate.businessId())) {
                    continue;
                }
                items.add(new SearchSuggestItemVO(
                        TYPE_EDITION,
                        candidate.businessId(),
                        candidate.text(),
                        candidate.contestName()
                ));
            }
        }
        return items;
    }

    private Map<String, SuggestCandidate> contestWinnerByText(
            List<SuggestCandidate> candidates,
            Set<String> visibleContests
    ) {
        Map<String, SuggestCandidate> winners = new LinkedHashMap<>();
        for (SuggestCandidate candidate : candidates) {
            if (!TYPE_CONTEST.equals(candidate.type())
                    || !visibleContests.contains(candidate.businessId())) {
                continue;
            }
            String normalizedText = normalizeText(candidate.text());
            SuggestCandidate existing = winners.get(normalizedText);
            if (existing == null || isBetter(candidate, existing)) {
                winners.put(normalizedText, candidate);
            }
        }
        return winners;
    }

    private Map<String, SuggestCandidate> contestBestByBusiness(
            List<SuggestCandidate> candidates,
            Set<String> visibleContests
    ) {
        Map<String, SuggestCandidate> best = new HashMap<>();
        for (SuggestCandidate candidate : candidates) {
            if (!TYPE_CONTEST.equals(candidate.type())
                    || !visibleContests.contains(candidate.businessId())) {
                continue;
            }
            SuggestCandidate existing = best.get(candidate.businessId());
            if (existing == null || isBetter(candidate, existing)) {
                best.put(candidate.businessId(), candidate);
            }
        }
        return best;
    }

    private boolean isBetter(SuggestCandidate candidate, SuggestCandidate existing) {
        if (candidate.score() != existing.score()) {
            return candidate.score() > existing.score();
        }
        return candidate.businessId().compareTo(existing.businessId()) < 0;
    }

    private List<MatchedEditionVO> matchedEditions(List<SearchHit> group) {
        Map<String, MatchedEditionVO> unique = new LinkedHashMap<>();
        for (SearchHit hit : group) {
            if (hit.editionId() == null) {
                continue;
            }
            unique.putIfAbsent(
                    hit.editionId(),
                    new MatchedEditionVO(hit.editionId(), hit.editionName())
            );
            if (unique.size() >= MATCHED_EDITION_LIMIT) {
                break;
            }
        }
        return new ArrayList<>(unique.values());
    }

    private SearchHighlightsVO highlights(Map<String, List<String>> fragments) {
        Map<String, List<String>> source = fragments == null ? Map.of() : fragments;
        return new SearchHighlightsVO(
                segments(source.get("contest_name")),
                segments(source.get("edition_name")),
                segments(source.get("intro"))
        );
    }

    private List<HighlightSegmentVO> segments(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<HighlightSegmentVO> segments = new ArrayList<>();
        for (String value : values) {
            appendSegments(value, segments);
        }
        return segments;
    }

    private void appendSegments(String value, List<HighlightSegmentVO> segments) {
        if (value == null || value.isEmpty()) {
            return;
        }
        boolean highlighted = false;
        StringBuilder buffer = new StringBuilder();
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current == HIGHLIGHT_START) {
                flush(buffer, highlighted, segments);
                highlighted = true;
            } else if (current == HIGHLIGHT_END) {
                flush(buffer, true, segments);
                highlighted = false;
            } else {
                buffer.append(current);
            }
        }
        flush(buffer, highlighted, segments);
    }

    private void flush(
            StringBuilder buffer,
            boolean highlighted,
            List<HighlightSegmentVO> segments
    ) {
        if (buffer.length() == 0) {
            return;
        }
        segments.add(new HighlightSegmentVO(buffer.toString(), highlighted));
        buffer.setLength(0);
    }

    private List<Object> nextSearchAfter(boolean hasMore, List<SearchHit> hits) {
        if (!hasMore || hits.isEmpty()) {
            return null;
        }
        SearchHit last = hits.get(hits.size() - 1);
        List<Object> cursor = new ArrayList<>(2);
        cursor.add(last.score());
        cursor.add(last.editionId());
        return cursor;
    }

    private String requireKeyword(String query) {
        String keyword = trimToNull(query);
        if (keyword == null
                || keyword.codePointCount(0, keyword.length()) < MIN_KEYWORD_LENGTH) {
            throw invalidParam("关键词至少需要 " + MIN_KEYWORD_LENGTH + " 个字符");
        }
        return keyword;
    }

    private int suggestLimit(Integer limit) {
        if (limit == null) {
            return SUGGEST_DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > SUGGEST_MAX_LIMIT) {
            throw invalidParam("limit 必须在 1 到 8 之间");
        }
        return limit;
    }

    private int searchSize(Integer size) {
        if (size == null) {
            return SEARCH_DEFAULT_SIZE;
        }
        if (size < 1 || size > SEARCH_MAX_SIZE) {
            throw invalidParam("size 必须在 1 到 50 之间");
        }
        return size;
    }

    private String normalizeLevel(String level) {
        String normalized = trimToNull(level);
        if (normalized == null) {
            return null;
        }
        String upper = normalized.toUpperCase(Locale.ROOT);
        if (!SUPPORTED_LEVELS.contains(upper)) {
            throw invalidParam("level 只能是 SCHOOL、PROVINCE 或 NATIONAL");
        }
        return upper;
    }

    private List<Object> normalizeSearchAfter(List<String> searchAfter) {
        if (searchAfter == null || searchAfter.isEmpty()) {
            return List.of();
        }
        if (searchAfter.size() != 2) {
            throw invalidParam("search_after 必须包含两个值");
        }
        String score = trimToNull(searchAfter.get(0));
        String editionId = trimToNull(searchAfter.get(1));
        if (score == null || editionId == null) {
            throw invalidParam("search_after 结构非法");
        }
        double parsedScore;
        try {
            parsedScore = Double.parseDouble(score);
        } catch (NumberFormatException exception) {
            throw invalidParam("search_after 结构非法");
        }
        if (Double.isNaN(parsedScore) || Double.isInfinite(parsedScore)) {
            throw invalidParam("search_after 结构非法");
        }
        List<Object> cursor = new ArrayList<>(2);
        cursor.add(parsedScore);
        cursor.add(editionId);
        return cursor;
    }

    private String normalizeText(String text) {
        return text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private BizException invalidParam(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }
}
