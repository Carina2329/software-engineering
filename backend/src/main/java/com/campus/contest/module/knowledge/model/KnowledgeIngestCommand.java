package com.campus.contest.module.knowledge.model;

import java.nio.file.Path;
import java.time.LocalDateTime;

/**
 * 离线知识库入库命令参数。
 *
 * @param file          待入库的本地 MD/TXT 文件
 * @param title         文档标题，为空时取文件名去掉扩展名
 * @param scopeType     范围类型字符串，会被解析为 {@link com.campus.contest.module.knowledge.enums.KnowledgeScopeType}
 * @param scopeId       范围标识；当前入库实现按范围类型从对应字段重新归一化，不直接使用该值
 * @param provinceCode  省份编码，PROVINCE 范围必填
 * @param contestId     竞赛 ID，CONTEST 范围必填
 * @param editionId     届次 ID，EDITION 范围必填
 * @param schoolId      学校 ID，SCHOOL 范围必填
 * @param uploadedBy    上传人用户 ID，为空时记为 0
 * @param effectiveFrom 生效开始时间，可为空
 * @param effectiveTo   生效结束时间，可为空
 * @param publish       入库完成后是否立即发布
 */
public record KnowledgeIngestCommand(
        Path file,
        String title,
        String scopeType,
        String scopeId,
        String provinceCode,
        Long contestId,
        Long editionId,
        Long schoolId,
        Long uploadedBy,
        LocalDateTime effectiveFrom,
        LocalDateTime effectiveTo,
        boolean publish
) {
}
