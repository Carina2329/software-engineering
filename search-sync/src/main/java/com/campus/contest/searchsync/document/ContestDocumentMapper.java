package com.campus.contest.searchsync.document;

import com.campus.contest.searchsync.model.ContestSearchDocument;
import com.campus.contest.searchsync.model.ContestSearchRow;

/**
 * 将 MySQL 查询行转换为 strict mapping 对应的 ES 文档。
 *
 * <p>这个类是数据库模型和索引模型之间唯一的映射边界：业务 ID 转字符串、
 * 数据库状态数字转枚举名、时间补上海时区、suggest input 一次性生成。</p>
 */
public final class ContestDocumentMapper {

    /**
     * 把一条完整数据库行映射成一个届次文档。
     *
     * <p>这里是 MySQL 模型和 ES 索引模型之间唯一的转换入口：业务 ID 统一字符串化，
     * 数据库数字状态转 ES 约定枚举名，时间补 +08:00，并生成 completion suggest。</p>
     */
    public ContestSearchDocument map(ContestSearchRow row) {
        return new ContestSearchDocument(
                Long.toString(row.editionId()),
                Long.toString(row.contestId()),
                row.contestName(),
                row.seriesCode(),
                row.category(),
                row.categoryName(),
                row.level(),
                row.organizer(),
                row.intro(),
                row.editionName(),
                row.year(),
                statusName(row.statusCode()),
                row.visibility(),
                row.ownerOrgId() == null ? null : Long.toString(row.ownerOrgId()),
                row.schoolId() == null ? null : Long.toString(row.schoolId()),
                row.provinceCode(),
                OccurredAt.from(row.registerDeadline()),
                OccurredAt.from(row.workDeadline()),
                OccurredAt.from(row.updatedAt()),
                ContestSearchDocument.suggest(row.contestName(), row.editionName())
        );
    }

    /**
     * 把 contest_edition.status 的 tinyint 转为真实 EditionStatus 名称。
     * 未登记数字直接失败，避免把未知状态静默写成可见文档。
     *
     * <p>数据库值映射：0=DRAFT，1=REGISTERING，2=SUBMITTING，3=REVIEWING，
     * 4=PUBLISHING，5=ARCHIVED。ES 查询端按枚举名做权限过滤，因此两边必须一致。</p>
     */
    private String statusName(int statusCode) {
        return switch (statusCode) {
            case 0 -> "DRAFT";
            case 1 -> "REGISTERING";
            case 2 -> "SUBMITTING";
            case 3 -> "REVIEWING";
            case 4 -> "PUBLISHING";
            case 5 -> "ARCHIVED";
            default -> throw new IllegalArgumentException(
                    "unsupported contest edition status: " + statusCode
            );
        };
    }
}
