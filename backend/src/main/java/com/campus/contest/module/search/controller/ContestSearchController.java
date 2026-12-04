package com.campus.contest.module.search.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.search.service.ContestSearchService;
import com.campus.contest.module.search.vo.SearchResultVO;
import com.campus.contest.module.search.vo.SearchSuggestVO;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/search/contests")
@RequiredArgsConstructor
public class ContestSearchController {

    private final ContestSearchService contestSearchService;

    /** EP-109 */
    @GetMapping("/suggest")
    @PreAuthorize("isAuthenticated()")
    public Result<SearchSuggestVO> suggest(
            @RequestParam("q") String q,
            @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return Result.ok(contestSearchService.suggest(q, limit));
    }

    /** EP-110 */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public Result<SearchResultVO> search(
            @RequestParam("q") String q,
            @RequestParam(value = "level", required = false) String level,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "size", required = false) Integer size,
            @RequestParam(value = "search_after", required = false) List<String> searchAfter
    ) {
        return Result.ok(contestSearchService.search(q, level, category, size, searchAfter));
    }
}
