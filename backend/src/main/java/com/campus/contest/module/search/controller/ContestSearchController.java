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

    /**
     * EP-109：竞赛/届次名称下拉联想。
     *
     * <p>Controller 只负责接收参数和登录校验，关键词长度、completion 候选、
     * 权限二次过滤、去重和条数上限全部由 {@link ContestSearchService#suggest}
     * 处理。这样 HTTP 协议和搜索策略不会混在同一个类里。</p>
     */
    @GetMapping("/suggest")
    @PreAuthorize("isAuthenticated()")
    public Result<SearchSuggestVO> suggest(
            @RequestParam("q") String q,
            @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return Result.ok(contestSearchService.suggest(q, limit));
    }

    /**
     * EP-110：竞赛全文检索。
     *
     * <p>{@code searchAfter} 是上一页末尾的 {@code [_score, edition_id]}，
     * 不是页码。服务端会先根据当前用户生成数据安全条件，再执行 ES 查询，
     * 客户端不能通过参数指定 status、visibility 等授权条件。</p>
     */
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
