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

/**
 * 评审成绩排名与导出控制器（EP-120 排名预览 / EP-121 Excel 导出）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：作品评审 → review 模块接口层。</li>
 *   <li>依赖：只注入 {@link ReviewRankingService}，全部业务逻辑（权限、状态机、排名计算、Excel 生成、审计）在 Service 实现中。</li>
 *   <li>方法结构：
 *       <ol>
 *         <li>{@link #ranking(Long, String)} —— GET /api/v1/editions/{edition_id}/review-ranking，返回 JSON 排名视图；</li>
 *         <li>{@link #export(Long, String)} —— GET /api/v1/editions/{edition_id}/review-ranking/export，返回 xlsx 二进制流；</li>
 *         <li>{@link #contentDisposition(Long, String)} —— 组装下载响应头（ASCII 回退名 + RFC 5987 中文名）；</li>
 *         <li>{@link #encode(String)} —— URL 编码文件名，把 + 替换回 %20。</li>
 *       </ol>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>功能权限：两个接口都要求 {@code review:result:view} 权限；无权限时方法级鉴权抛 AccessDeniedException，
 *       由 {@code ReviewRankingAccessDeniedAdvice} 转成 403 + 30003（不依赖公共兜底处理器变成 500）。</li>
 *   <li>top_n 参数：以字符串接收（省略/空串/纯空白表示返回全部，非空必须为十进制正整数且不超过 10000），
 *       解析口径统一在 Service 的 parseTopN 中，Controller 不做类型转换。</li>
 *   <li>导出响应设计：返回 byte[]，Content-Type 为 xlsx 的 MIME；Content-Disposition 同时给出
 *       ASCII 回退文件名 {@code review-ranking-<editionId>.xlsx} 与 RFC 5987 的 {@code filename*=UTF-8''}
 *       中文原名（含届次名与“全部/前N”范围），支持 filename* 的客户端优先使用中文名，旧客户端回退 ASCII；
 *       同时设置 Cache-Control: no-store，避免浏览器缓存带权限的结果文件。</li>
 *   <li>指标 7 约束：本控制器只做本次补强（top_n 上限与只读事务、ASCII 文件名回退），未改路径、方法、状态码，
 *       也未新增 Location 头。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ReviewRankingController {

    /** xlsx 文件的 MIME 类型（不用字符串常量，避免手写错误）。 */
    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    /** 评审排名业务服务。 */
    private final ReviewRankingService service;

    /**
     * EP-120 评审成绩排名预览。
     *
     * <p>实现：@PreAuthorize 校验 review:result:view → 把 editionId 与原始 top_n 字符串交给 Service
     * （Service 内部校验届次存在、可管理、已开放，再计算排名）→ 包装为统一 Result。</p>
     */
    @GetMapping("/editions/{edition_id}/review-ranking")
    @PreAuthorize("hasAuthority('review:result:view')") // 功能权限：查看评审结果/排名
    public Result<ReviewVos.ReviewRankingVO> ranking(
            @PathVariable("edition_id") Long editionId, // 路径参数：届次 ID
            @RequestParam(value = "top_n", required = false) String topN
            // 查询参数 top_n：保持 String 接收，省略/空串/纯空白=全部，非空须为十进制正整数（上限在 Service 校验）
    ) {
        // 调用服务层计算排名并包装成统一响应
        return Result.ok(service.ranking(editionId, topN));
    }

    /**
     * EP-121 评审成绩排名 Excel 导出。
     *
     * <p>实现：Service 在事务内完成权限/开放状态校验、排名计算、Excel 生成与导出审计后返回
     * {@link ReviewRankingExportFile}；Controller 只负责组装响应头与响应体。</p>
     */
    @GetMapping("/editions/{edition_id}/review-ranking/export")
    @PreAuthorize("hasAuthority('review:result:view')") // 功能权限：导出评审成绩排名
    public ResponseEntity<byte[]> export(
            @PathVariable("edition_id") Long editionId, // 路径参数：届次 ID
            @RequestParam(value = "top_n", required = false) String topN // 查询参数：同排名预览的解析口径
    ) {
        // 调用服务层生成导出文件（含排名查询、Excel 生成与审计）
        ReviewRankingExportFile file = service.export(editionId, topN);
        // 组装 xlsx 下载响应：内容类型、内容长度、下载文件名、禁用缓存、二进制内容
        return ResponseEntity.ok()
                .contentType(XLSX) // Content-Type: xlsx MIME
                .contentLength(file.content().length) // Content-Length: 字节长度
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        contentDisposition(editionId, file.filename())) // 同时带 ASCII 回退与 UTF-8 文件名
                .header(HttpHeaders.CACHE_CONTROL, "no-store") // 禁止缓存带权限的业务结果
                .body(file.content()); // 响应体：Excel 字节数组
    }

    /**
     * 同时提供 ASCII 回退文件名与 RFC 5987 的 filename*：
     * 支持 filename* 的客户端（含本项目前端）优先使用中文原名，旧客户端则回退到纯 ASCII 名称。
     */
    private String contentDisposition(Long editionId, String filename) {
        // filename="..." 是纯 ASCII 回退名；filename*=UTF-8''... 是 URL 编码后的中文原始文件名
        return "attachment; filename=\"review-ranking-" + editionId + ".xlsx\"; filename*=UTF-8''"
                + encode(filename);
    }

    /** 用 UTF-8 对中文文件名做 URL 编码，并把 URLEncoder 产生的 "+" 还原为 "%20"（RFC 5987 要求）。 */
    private String encode(String value) {
        // URLEncoder 会把空格编码成 +，这里替换成 %20 以符合 RFC 5987
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}