package com.campus.contest.module.search.gateway;

import com.campus.contest.module.contest.mapper.ContestAccessCriteria;

import java.util.List;
import java.util.Map;

/**
 * 检索数据访问边界。实现使用 Elasticsearch，测试可替换为受控数据源，
 * 但安全过滤必须由实现内部调用统一的 SearchSecurityQueryBuilder 生成。
 */
public interface ContestSearchGateway {

    /**
     * completion suggester 生成候选，数量必须大于最终返回上限。
     */
    List<SuggestCandidate> suggest(String prefix, int candidateSize);

    /**
     * 使用与正式搜索相同的安全过滤器，返回候选竞赛中当前用户可见的 contest_id。
     */
    List<String> filterVisibleContests(List<String> contestIds, ContestAccessCriteria criteria);

    /**
     * 使用与正式搜索相同的安全过滤器，返回候选届次中当前用户可见的 edition_id。
     */
    List<String> filterVisibleEditions(List<String> editionIds, ContestAccessCriteria criteria);

    /**
     * completion 过滤后不足 limit 时的安全 fallback：
     * 在同一个安全过滤器下对竞赛名、届次名、分类名做普通全文召回。
     */
    List<SuggestCandidate> fallbackSuggest(
            String keyword,
            int candidateSize,
            ContestAccessCriteria criteria
    );

    /**
     * 正式检索，内部按 size + 1 取数，由上层判断是否存在下一页。
     */
    SearchPage search(SearchRequestView request, ContestAccessCriteria criteria);

    record SuggestCandidate(
            String type,
            String businessId,
            String text,
            String contestName,
            double score
    ) {
    }

    record MatchedEdition(String editionId, String editionName) {
    }

    record SearchRequestView(
            String keyword,
            String level,
            String category,
            int size,
            List<Object> searchAfter
    ) {
    }

    record SearchHit(
            String editionId,
            String contestId,
            String contestName,
            String editionName,
            String category,
            String categoryName,
            String organizer,
            String level,
            String status,
            double score,
            List<MatchedEdition> matchedEditions,
            Map<String, List<String>> highlightFragments
    ) {
    }

    record SearchPage(List<SearchHit> hits) {
    }
}
