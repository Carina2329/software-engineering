package com.campus.contest.searchsync.model;

import java.time.LocalDateTime;

/**
 * MySQL 查询出的扁平化搜索行。
 *
 * <p>它不是最终 ES 文档：statusCode 仍是数字，时间仍是 LocalDateTime，
 * 由 ContestDocumentMapper 转换成索引约定格式。</p>
 *
 * @param editionId        届次主键，最终用作 ES 文档 _id
 * @param contestId        所属竞赛系列主键
 * @param contestName      竞赛名称（来自 contest 表）
 * @param seriesCode       竞赛系列编码
 * @param category         分类编码（来自 contest.category）
 * @param categoryName     分类中文名（来自分类字典左连接）
 * @param level            竞赛级别 SCHOOL/PROVINCE/NATIONAL
 * @param organizer        主办方
 * @param intro            竞赛简介
 * @param editionName      届次名称
 * @param year             届次年份
 * @param statusCode       contest_edition.status 的数据库整数值
 * @param visibility       可见范围枚举名
 * @param ownerOrgId       主办组织 ID，可能为 null
 * @param schoolId         校级范围学校 ID，可能为 null
 * @param provinceCode     省级范围省份编码，可能为 null
 * @param registerDeadline 报名截止时间，可能为 null
 * @param workDeadline     作品截止时间，可能为 null
 * @param updatedAt        竞赛/届次最近更新时间
 */
public record ContestSearchRow(
        long editionId,
        long contestId,
        String contestName,
        String seriesCode,
        String category,
        String categoryName,
        String level,
        String organizer,
        String intro,
        String editionName,
        int year,
        int statusCode,
        String visibility,
        Long ownerOrgId,
        Long schoolId,
        String provinceCode,
        LocalDateTime registerDeadline,
        LocalDateTime workDeadline,
        LocalDateTime updatedAt
) {
}
