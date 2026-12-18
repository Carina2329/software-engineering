package com.campus.contest.module.knowledge.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.ai.client.EmbeddingClient;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.enums.EditionStatus;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.knowledge.entity.KnowledgeChunkDO;
import com.campus.contest.module.knowledge.entity.KnowledgeDocDO;
import com.campus.contest.module.knowledge.enums.KnowledgeDocStatus;
import com.campus.contest.module.knowledge.enums.KnowledgeScopeType;
import com.campus.contest.module.knowledge.mapper.KnowledgeChunkMapper;
import com.campus.contest.module.knowledge.mapper.KnowledgeDocMapper;
import com.campus.contest.module.knowledge.model.BulkIndexResult;
import com.campus.contest.module.knowledge.model.IndexVerifyResult;
import com.campus.contest.module.knowledge.model.KnowledgeChunkDraft;
import com.campus.contest.module.knowledge.model.KnowledgeIndexDocument;
import com.campus.contest.module.knowledge.model.KnowledgeIngestCommand;
import com.campus.contest.storage.StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * v1 离线知识库入库。
 *
 * <p>只支持 MD/TXT 与本地离线命令，不开放管理 API/页面。入库流程：
 * StorageService 写原件 → 切片 → 批量 Embedding → ES bulk → item/差集校验 →
 * READY → 发布时先切别名，再删除旧版本 chunk → PUBLISHED → 旧版本置 ARCHIVED。
 * 切别名前失败会清理本次已写入的新 chunk；进入删除旧 chunk 的破坏性阶段后失败
 * 保留新 chunk，避免新旧版本都不存在。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeIngestService {

    private static final long MAX_FILE_BYTES = 5L * 1024L * 1024L;
    private static final int EMBED_BATCH_SIZE = 32;

    private final AiProperties properties;
    private final KnowledgeChunker chunker;
    private final EmbeddingClient embeddingClient;
    private final KnowledgeIndexGateway indexGateway;
    private final KnowledgeDocMapper docMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final ContestEditionMapper editionMapper;
    private final StorageService storageService;
    private final Clock clock;

    public KnowledgeDocDO ingest(KnowledgeIngestCommand command) {
        validate(command);
        List<String> previousDocIds = new ArrayList<>();
        List<KnowledgeDocDO> previousDocs = new ArrayList<>();
        Set<String> writtenChunkIds = new LinkedHashSet<>();
        boolean[] cleanupOnFailure = {true};
        String stagingIndex = null;
        try {
            byte[] bytes = Files.readAllBytes(command.file());
            if (bytes.length == 0) {
                throw new IllegalArgumentException("文档内容为空");
            }
            if (bytes.length > MAX_FILE_BYTES) {
                throw new IllegalArgumentException("文档超过 5MB 限制");
            }
            String sha256 = sha256(bytes);
            String scopeType = KnowledgeScopeType.parse(command.scopeType()).name();
            String scopeId = normalizeScopeId(command, scopeType);
            KnowledgeDocDO existing = docMapper.selectOne(Wrappers.<KnowledgeDocDO>lambdaQuery()
                    .eq(KnowledgeDocDO::getSha256, sha256)
                    .eq(KnowledgeDocDO::getScopeType, scopeType)
                    .eq(KnowledgeDocDO::getScopeId, scopeId)
                    .last("LIMIT 1"));
            if (existing != null && !KnowledgeDocStatus.FAILED.name().equals(existing.getStatus())) {
                return existing;
            }

            String extension = extensionOf(command.file());
            String relativePath = "ai/knowledge/" + sha256 + "." + extension;
            storageService.write(relativePath, new ByteArrayInputStream(bytes));

            int version = nextVersion(command, scopeType, scopeId);
            previousDocs.addAll(previousVersions(
                    titleOf(command), scopeType, scopeId, version,
                    existing == null ? null : existing.getId()));
            previousDocIds.addAll(previousDocs.stream()
                    .map(doc -> String.valueOf(doc.getId()))
                    .toList());
            LocalDateTime now = LocalDateTime.now(clock);
            KnowledgeDocDO doc = existing == null ? new KnowledgeDocDO() : existing;
            doc.setTitle(StringUtils.hasText(command.title()) ? command.title().trim() : fileTitle(command.file()));
            doc.setScopeType(scopeType);
            doc.setScopeId(scopeId);
            doc.setProvinceCode(command.provinceCode());
            doc.setContestId(command.contestId());
            doc.setEditionId(command.editionId());
            doc.setSchoolId(command.schoolId());
            doc.setStorageType(storageService.type() == 2 ? "seaweedfs" : "local");
            doc.setStoragePath(relativePath);
            doc.setSha256(sha256);
            doc.setFileSize((long) bytes.length);
            doc.setOriginalName(command.file().getFileName().toString());
            doc.setMimeType("md".equals(extension) ? "text/markdown" : "text/plain");
            doc.setVersion(version);
            doc.setStatus(KnowledgeDocStatus.UPLOADED.name());
            doc.setEffectiveFrom(command.effectiveFrom());
            doc.setEffectiveTo(command.effectiveTo());
            doc.setUploadedBy(command.uploadedBy() == null ? 0L : command.uploadedBy());
            doc.setUpdatedAt(now);
            if (doc.getId() == null) {
                doc.setCreatedAt(now);
                docMapper.insert(doc);
            } else {
                docMapper.updateById(doc);
            }

            updateStatus(doc, KnowledgeDocStatus.PARSING);
            String text = new String(bytes, StandardCharsets.UTF_8);
            List<KnowledgeChunkDraft> drafts = chunker.chunk(
                    text,
                    properties.getChunkSize(),
                    properties.getChunkOverlap()
            );
            if (drafts.isEmpty()) {
                throw new IllegalStateException("文档切片为空");
            }
            List<KnowledgeChunkDO> chunks = saveChunks(doc, drafts);
            List<List<Float>> vectors = embed(chunks.stream().map(KnowledgeChunkDO::getContent).toList());
            ContestEditionDO edition = doc.getEditionId() == null
                    ? null
                    : editionMapper.selectById(doc.getEditionId());
            List<KnowledgeIndexDocument> documents = buildIndexDocuments(doc, chunks, vectors, edition);
            writtenChunkIds.addAll(documents.stream()
                    .map(KnowledgeIndexDocument::chunkId)
                    .toList());
            updateStatus(doc, KnowledgeDocStatus.EMBEDDED);

            // 每次入库写入独立 staging 索引，未发布前不会进入线上别名。
            stagingIndex = indexGateway.createStagingIndex(String.valueOf(doc.getId()));
            indexGateway.copyFromAlias(stagingIndex, String.valueOf(doc.getId()));
            writeAndVerify(stagingIndex, documents);
            updateStatus(doc, KnowledgeDocStatus.READY);
            if (command.publish()) {
                publishInternal(doc, previousDocIds, stagingIndex, () -> cleanupOnFailure[0] = false);
                archiveDocs(previousDocs);
            }
            return doc;
        } catch (BizException exception) {
            if (cleanupOnFailure[0]) {
                cleanupWrittenChunks(stagingIndex, writtenChunkIds);
                deleteStagingQuietly(stagingIndex);
            }
            markFailedIfPossible(command);
            throw exception;
        } catch (Exception exception) {
            if (cleanupOnFailure[0]) {
                cleanupWrittenChunks(stagingIndex, writtenChunkIds);
                deleteStagingQuietly(stagingIndex);
            }
            markFailedIfPossible(command);
            log.warn("knowledge ingest failed: {}", exception.getClass().getSimpleName());
            throw new BizException(
                    ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                    "知识库入库失败：" + exception.getMessage()
            );
        }
    }

    public KnowledgeDocDO publish(KnowledgeDocDO doc) {
        return publish(doc, List.of());
    }

    /**
     * 发布新版本：先切别名（非破坏、失败可完整清理新 chunk），再删除旧版本文档的 chunk。
     * 删除旧 chunk 前通过回调标记破坏性阶段开始，之后的失败不再清理新 chunk，
     * 避免出现旧版本与新版本同时不存在的情况。
     */
    public KnowledgeDocDO publish(KnowledgeDocDO doc, Collection<String> previousDocIds) {
        String stagingIndex = indexGateway.stagingIndexName(String.valueOf(doc.getId()));
        return publishInternal(doc, previousDocIds, stagingIndex, () -> {
        });
    }

    private KnowledgeDocDO publishInternal(
            KnowledgeDocDO doc,
            Collection<String> previousDocIds,
            String stagingIndex,
            Runnable beforeDeletePrevious
    ) {
        if (!KnowledgeDocStatus.READY.name().equals(doc.getStatus())
                && !KnowledgeDocStatus.PUBLISHED.name().equals(doc.getStatus())) {
            throw new IllegalStateException("文档状态不允许发布");
        }
        String previousIndex = indexGateway.currentAliasIndex();
        // 先把 staging 文档标记为 PUBLISHED，再原子切别名，保证检索只命中一个版本。
        indexGateway.markPublished(stagingIndex, List.of(String.valueOf(doc.getId())));
        indexGateway.switchAliasTo(stagingIndex);
        if (previousDocIds != null && !previousDocIds.isEmpty()) {
            beforeDeletePrevious.run();
            indexGateway.deleteByDocIds(stagingIndex, previousDocIds);
        }
        if (previousIndex != null && !previousIndex.equals(stagingIndex)) {
            indexGateway.deleteIndex(previousIndex);
        }
        doc.setStatus(KnowledgeDocStatus.PUBLISHED.name());
        doc.setPublishedAt(LocalDateTime.now(clock));
        doc.setUpdatedAt(LocalDateTime.now(clock));
        docMapper.updateById(doc);
        return doc;
    }

    private void archiveDocs(List<KnowledgeDocDO> previousDocs) {
        for (KnowledgeDocDO previous : previousDocs) {
            if (previous.getId() == null
                    || KnowledgeDocStatus.ARCHIVED.name().equals(previous.getStatus())) {
                continue;
            }
            previous.setStatus(KnowledgeDocStatus.ARCHIVED.name());
            previous.setUpdatedAt(LocalDateTime.now(clock));
            docMapper.updateById(previous);
        }
    }

    private void cleanupWrittenChunks(String index, Set<String> writtenChunkIds) {
        if (index == null || writtenChunkIds.isEmpty()) {
            return;
        }
        try {
            indexGateway.deleteByChunkIds(index, writtenChunkIds);
        } catch (Exception exception) {
            log.warn("cleanup failed knowledge chunks error: {}", exception.getClass().getSimpleName());
        }
    }

    private void deleteStagingQuietly(String stagingIndex) {
        if (stagingIndex == null) {
            return;
        }
        try {
            indexGateway.deleteIndex(stagingIndex);
        } catch (Exception exception) {
            log.warn("cleanup failed staging index error: {}", exception.getClass().getSimpleName());
        }
    }

    private void writeAndVerify(String index, List<KnowledgeIndexDocument> documents) {
        BulkIndexResult result = indexGateway.bulkIndex(index, documents);
        if (!result.success()) {
            Set<String> failed = Set.copyOf(result.failedIds());
            List<KnowledgeIndexDocument> retry = documents.stream()
                    .filter(document -> failed.contains(document.chunkId()))
                    .toList();
            if (retry.isEmpty()) {
                throw new IllegalStateException("ES bulk 写入失败");
            }
            BulkIndexResult retryResult = indexGateway.bulkIndex(index, retry);
            if (!retryResult.success()) {
                throw new IllegalStateException("ES bulk 差集重试失败: " + retryResult.failedIds());
            }
        }
        Set<String> expectedIds = documents.stream()
                .map(KnowledgeIndexDocument::chunkId)
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        IndexVerifyResult verify = indexGateway.verifyIds(index, expectedIds);
        if (!verify.consistent()) {
            throw new IllegalStateException("ES 写入校验不一致，缺失=" + verify.missingIds()
                    + "，多余=" + verify.extraIds());
        }
    }

    private List<KnowledgeChunkDO> saveChunks(KnowledgeDocDO doc, List<KnowledgeChunkDraft> drafts) {
        chunkMapper.delete(Wrappers.<KnowledgeChunkDO>lambdaQuery()
                .eq(KnowledgeChunkDO::getDocId, doc.getId())
                .eq(KnowledgeChunkDO::getDocVersion, doc.getVersion()));
        LocalDateTime now = LocalDateTime.now(clock);
        List<KnowledgeChunkDO> saved = new ArrayList<>();
        for (KnowledgeChunkDraft draft : drafts) {
            KnowledgeChunkDO chunk = new KnowledgeChunkDO();
            chunk.setDocId(doc.getId());
            chunk.setDocVersion(doc.getVersion());
            chunk.setChunkNo(draft.chunkNo());
            chunk.setSectionPath(draft.sectionPath());
            chunk.setPageNo(draft.pageNo());
            chunk.setContent(draft.content());
            chunk.setTokenCount(draft.tokenCount());
            chunk.setCreatedAt(now);
            chunkMapper.insert(chunk);
            saved.add(chunk);
        }
        return saved;
    }

    private List<List<Float>> embed(List<String> texts) {
        List<List<Float>> result = new ArrayList<>();
        for (int start = 0; start < texts.size(); start += EMBED_BATCH_SIZE) {
            List<String> batch = texts.subList(start, Math.min(texts.size(), start + EMBED_BATCH_SIZE));
            List<float[]> vectors = embeddingClient.embed(batch);
            if (vectors.size() != batch.size()) {
                throw new IllegalStateException("Embedding 返回数量不匹配");
            }
            for (float[] vector : vectors) {
                List<Float> values = new ArrayList<>(vector.length);
                for (float value : vector) {
                    values.add(value);
                }
                result.add(values);
            }
        }
        return result;
    }

    private List<KnowledgeIndexDocument> buildIndexDocuments(
            KnowledgeDocDO doc,
            List<KnowledgeChunkDO> chunks,
            List<List<Float>> vectors,
            ContestEditionDO edition
    ) {
        SecurityFields security = securityFields(doc, edition);
        List<KnowledgeIndexDocument> documents = new ArrayList<>();
        for (int index = 0; index < chunks.size(); index++) {
            KnowledgeChunkDO chunk = chunks.get(index);
            documents.add(new KnowledgeIndexDocument(
                    chunk.chunkKey(),
                    String.valueOf(doc.getId()),
                    doc.getVersion(),
                    chunk.getChunkNo(),
                    doc.getTitle(),
                    chunk.getSectionPath(),
                    chunk.getPageNo(),
                    chunk.getContent(),
                    vectors.get(index),
                    doc.getScopeType(),
                    security.provinceCode(),
                    doc.getContestId() == null ? null : String.valueOf(doc.getContestId()),
                    doc.getEditionId() == null ? null : String.valueOf(doc.getEditionId()),
                    security.schoolId(),
                    security.ownerOrgId(),
                    security.status(),
                    security.visibility(),
                    doc.getEffectiveFrom() == null ? null : doc.getEffectiveFrom().toString(),
                    doc.getEffectiveTo() == null ? null : doc.getEffectiveTo().toString()
            ));
        }
        return documents;
    }

    private SecurityFields securityFields(KnowledgeDocDO doc, ContestEditionDO edition) {
        KnowledgeScopeType type = KnowledgeScopeType.parse(doc.getScopeType());
        if (type == KnowledgeScopeType.GLOBAL) {
            return new SecurityFields("READY", "PUBLIC", null, null, null);
        }
        if (type == KnowledgeScopeType.PROVINCE) {
            return new SecurityFields(
                    "READY",
                    "PROVINCE",
                    doc.getProvinceCode(),
                    doc.getSchoolId() == null ? null : String.valueOf(doc.getSchoolId()),
                    null
            );
        }
        if (type == KnowledgeScopeType.SCHOOL) {
            return new SecurityFields(
                    "READY",
                    "SCHOOL",
                    doc.getProvinceCode(),
                    doc.getSchoolId() == null ? null : String.valueOf(doc.getSchoolId()),
                    null
            );
        }
        if (edition != null) {
            return new SecurityFields(
                    EditionStatus.fromDatabaseValue(edition.getStatus()).name(),
                    edition.getVisibility(),
                    edition.getProvinceCode(),
                    edition.getSchoolId() == null ? null : String.valueOf(edition.getSchoolId()),
                    edition.getOwnerOrgId() == null ? null : String.valueOf(edition.getOwnerOrgId())
            );
        }
        return new SecurityFields("PUBLISHING", "PUBLIC", null, null, null);
    }

    private int nextVersion(KnowledgeIngestCommand command, String scopeType, String scopeId) {
        KnowledgeDocDO latest = docMapper.selectOne(Wrappers.<KnowledgeDocDO>lambdaQuery()
                .eq(KnowledgeDocDO::getTitle, titleOf(command))
                .eq(KnowledgeDocDO::getScopeType, scopeType)
                .eq(KnowledgeDocDO::getScopeId, scopeId)
                .orderByDesc(KnowledgeDocDO::getVersion)
                .last("LIMIT 1"));
        return latest == null || latest.getVersion() == null ? 1 : latest.getVersion() + 1;
    }

    private List<KnowledgeDocDO> previousVersions(
            String title,
            String scopeType,
            String scopeId,
            int currentVersion,
            Long excludeDocId
    ) {
        if (currentVersion <= 1) {
            return List.of();
        }
        List<KnowledgeDocDO> old = docMapper.selectList(Wrappers.<KnowledgeDocDO>lambdaQuery()
                .eq(KnowledgeDocDO::getTitle, StringUtils.hasText(title) ? title.trim() : title)
                .eq(KnowledgeDocDO::getScopeType, scopeType)
                .eq(KnowledgeDocDO::getScopeId, scopeId)
                .lt(KnowledgeDocDO::getVersion, currentVersion));
        return old.stream()
                .filter(doc -> doc.getId() != null && !doc.getId().equals(excludeDocId))
                .toList();
    }

    private void updateStatus(KnowledgeDocDO doc, KnowledgeDocStatus status) {
        doc.setStatus(status.name());
        doc.setUpdatedAt(LocalDateTime.now(clock));
        docMapper.updateById(doc);
    }

    private void markFailedIfPossible(KnowledgeIngestCommand command) {
        try {
            String title = titleOf(command);
            KnowledgeDocDO latest = docMapper.selectOne(Wrappers.<KnowledgeDocDO>lambdaQuery()
                    .eq(KnowledgeDocDO::getTitle, title)
                    .eq(KnowledgeDocDO::getScopeType, command.scopeType().toUpperCase(Locale.ROOT))
                    .eq(KnowledgeDocDO::getScopeId, normalizeScopeId(command, command.scopeType().toUpperCase(Locale.ROOT)))
                    .orderByDesc(KnowledgeDocDO::getVersion)
                    .last("LIMIT 1"));
            if (latest != null && !KnowledgeDocStatus.PUBLISHED.name().equals(latest.getStatus())) {
                updateStatus(latest, KnowledgeDocStatus.FAILED);
            }
        } catch (Exception ignored) {
            // 失败标记不影响主流程返回原始错误
        }
    }

    private void validate(KnowledgeIngestCommand command) {
        if (command == null || command.file() == null || !Files.isRegularFile(command.file())) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "知识库文件不存在");
        }
        String extension = extensionOf(command.file());
        if (!"md".equals(extension) && !"txt".equals(extension)) {
            throw new BizException(
                    ErrorCode.INVALID_PARAM.getCode(),
                    "v1 只支持 MD/TXT 知识库文档"
            );
        }
    }

    private static String extensionOf(java.nio.file.Path file) {
        String name = file.getFileName().toString();
        int index = name.lastIndexOf('.');
        return index < 0 ? "" : name.substring(index + 1).toLowerCase(Locale.ROOT);
    }

    private static String titleOf(KnowledgeIngestCommand command) {
        return StringUtils.hasText(command.title()) ? command.title().trim() : fileTitle(command.file());
    }

    private static String fileTitle(java.nio.file.Path file) {
        String name = file.getFileName().toString();
        int index = name.lastIndexOf('.');
        return index < 0 ? name : name.substring(0, index);
    }

    private static String normalizeScopeId(KnowledgeIngestCommand command, String scopeType) {
        KnowledgeScopeType type = KnowledgeScopeType.parse(scopeType);
        return switch (type) {
            case GLOBAL -> "0";
            case PROVINCE -> requireScopeId(command.provinceCode(), "PROVINCE");
            case CONTEST -> requireScopeId(command.contestId() == null ? null : String.valueOf(command.contestId()), "CONTEST");
            case EDITION -> requireScopeId(command.editionId() == null ? null : String.valueOf(command.editionId()), "EDITION");
            case SCHOOL -> requireScopeId(command.schoolId() == null ? null : String.valueOf(command.schoolId()), "SCHOOL");
        };
    }

    private static String requireScopeId(String value, String scope) {
        if (!StringUtils.hasText(value)) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), scope + " 范围必须提供 scope_id");
        }
        return value.trim();
    }

    private static String sha256(byte[] bytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(bytes));
    }

    private record SecurityFields(
            String status,
            String visibility,
            String provinceCode,
            String schoolId,
            String ownerOrgId
    ) {
    }
}
