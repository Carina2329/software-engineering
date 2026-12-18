package com.campus.contest.module.review.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.service.ReviewRankingService;
import com.campus.contest.module.review.vo.ReviewVos;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ReviewRankingController {

    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final ReviewRankingService service;

    @GetMapping("/editions/{edition_id}/review-ranking")
    @PreAuthorize("hasAuthority('review:result:view')")
    public Result<ReviewVos.ReviewRankingVO> ranking(
            @PathVariable("edition_id") Long editionId,
            @RequestParam(value = "top_n", required = false) String topN
    ) {
        return Result.ok(service.ranking(editionId, topN));
    }

    @GetMapping("/editions/{edition_id}/review-ranking/export")
    @PreAuthorize("hasAuthority('review:result:view')")
    public ResponseEntity<byte[]> export(
            @PathVariable("edition_id") Long editionId,
            @RequestParam(value = "top_n", required = false) String topN
    ) {
        ReviewRankingExportFile file = service.export(editionId, topN);
        return ResponseEntity.ok()
                .contentType(XLSX)
                .contentLength(file.content().length)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        contentDisposition(editionId, file.filename()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(file.content());
    }

    /**
     * 同时提供 ASCII 回退文件名与 RFC 5987 的 filename*：
     * 支持 filename* 的客户端（含本项目前端）优先使用中文原名，旧客户端则回退到纯 ASCII 名称。
     */
    private String contentDisposition(Long editionId, String filename) {
        return "attachment; filename=\"review-ranking-" + editionId + ".xlsx\"; filename*=UTF-8''"
                + encode(filename);
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
