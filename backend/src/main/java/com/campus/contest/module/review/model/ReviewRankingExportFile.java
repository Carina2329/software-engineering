package com.campus.contest.module.review.model;

/**
 * 评审成绩排名导出文件载体（EP-121）。
 *
 * <p><b>【功能说明】</b>由 ReviewRankingExcelService.generate 生成，包含两部分：
 * filename 是带届次名与“全部/前N”范围的中文下载文件名；content 是 xlsx 二进制字节。
 * ReviewRankingController 负责把它组装为 HTTP 响应（Content-Disposition 中再做 RFC 5987 编码与 ASCII 回退）。</p>
 *
 * @param filename 下载文件名（中文，未做响应头编码）
 * @param content  xlsx 文件字节内容
 */
public record ReviewRankingExportFile(
        String filename,
        byte[] content
) {
}