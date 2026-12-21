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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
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

    /** 发布锁等待时间上限（秒），超时视为发布繁忙并报错。 */
    private static final long PUBLISH_LOCK_WAIT_SECONDS = 30L;
    /**
     * 单实例发布锁：保证“复制 live 快照 → 切别名”串行执行，避免并发发布互相覆盖。
     * 多实例部署需要换成分布式锁（如 Redis 租约），已写入部署说明。
     */
    private final ReentrantLock publishLock = new ReentrantLock(true);

    /** 单个知识库文件大小上限 5MB，超出直接拒绝。 */
    private static final long MAX_FILE_BYTES = 5L * 1024L * 1024L;
    /** 批量 Embedding 的单批切片数量，避免单次请求过大。 */
    private static final int EMBED_BATCH_SIZE = 32;

    /** AI 模块配置，提供切片大小、重叠比例、索引名等参数。 */
    private final AiProperties properties;
    /** 文档切片器，把 MD/TXT 文本切成带章节路径的切片。 */
    private final KnowledgeChunker chunker;
    /** 向量化客户端，用于为切片和查询生成向量。 */
    private final EmbeddingClient embeddingClient;
    /** ES 知识库索引网关，负责 staging、别名切换与检索。 */
    private final KnowledgeIndexGateway indexGateway;
    /** 知识库文档表访问接口。 */
    private final KnowledgeDocMapper docMapper;
    /** 知识库切片表访问接口。 */
    private final KnowledgeChunkMapper chunkMapper;
    /** 届次表访问接口，用于读取届次安全字段写入索引。 */
    private final ContestEditionMapper editionMapper;
    /** 对象存储服务，用于保存文档原件。 */
    private final StorageService storageService;
    /** 时钟，便于测试中控制时间。 */
    private final Clock clock;

    /**
     * 执行一次离线知识库入库，可选择入库后立即发布。
     *
     * <p>流程：校验参数 → 读取并计算内容哈希 → 同范围同内容幂等判断 →
     * 保存原件 → 创建或复用文档记录 → 切片 → 批量向量化 → 构造索引文档 →
     * 写入并校验独立 staging 索引 → 标记 READY → 按需发布并归档旧版本。</p>
     *
     * <p>幂等与失败语义：</p>
     * <ul>
     *   <li>同范围同哈希且状态非 FAILED 的历史文档直接返回；若其状态为 READY 且本次要求发布，
     *       视为上次在切别名后、数据库标记前失败，直接重试发布并归档旧版本，不重写 chunk；</li>
     *   <li>切别名之前失败：清理本次已写入的 ES chunk 与 staging 索引，并尽力把最新文档标记 FAILED；</li>
     *   <li>进入发布阶段后失败：保留 staging 与已写 chunk，便于后续直接重试发布。</li>
     * </ul>
     *
     * @param command 入库命令
     * @return 入库后的文档实体（发布成功时为 PUBLISHED 状态）
     */
    public KnowledgeDocDO ingest(KnowledgeIngestCommand command) {
        // 先校验命令参数：文件存在且是普通文件，扩展名只能是 md/txt。
        validate(command);
        // previousDocIds/previousDocs 记录将被新版本替代的旧版本，发布成功后归档。
        List<String> previousDocIds = new ArrayList<>();
        List<KnowledgeDocDO> previousDocs = new ArrayList<>();
        // writtenChunkIds 记录本次写入 ES 的 chunkKey，切别名前失败时据此清理。
        Set<String> writtenChunkIds = new LinkedHashSet<>();
        // 用单元素数组在流程间共享清理开关：进入发布阶段后置 false，失败时保留 staging 便于重试。
        boolean[] cleanupOnFailure = {true};
        // 本次新建的 staging 索引名，初始为 null，创建后回填，供失败时清理。
        String stagingIndex = null;
        try {
            // 读取文件内容并校验非空与大小上限。
            byte[] bytes = Files.readAllBytes(command.file());
            // 文件内容为空时无法入库，直接抛参数异常。
            if (bytes.length == 0) {
                throw new IllegalArgumentException("文档内容为空");
            }
            // 超过 5MB 上限时直接拒绝，避免大文件拖垮切片和向量化。
            if (bytes.length > MAX_FILE_BYTES) {
                throw new IllegalArgumentException("文档超过 5MB 限制");
            }
            // 以“内容哈希 + 范围”作为幂等键，查询是否已存在同内容文档。
            String sha256 = sha256(bytes);
            // 解析并规范化范围类型名称，例如 GLOBAL、PROVINCE、EDITION 等。
            String scopeType = KnowledgeScopeType.parse(command.scopeType()).name();
            // 按范围类型归一化 scopeId，缺失必填范围字段时会抛参数异常。
            String scopeId = normalizeScopeId(command, scopeType);
            // 按内容哈希 + 范围类型 + 范围标识查询一条已有文档记录。
            KnowledgeDocDO existing = docMapper.selectOne(Wrappers.<KnowledgeDocDO>lambdaQuery()
                    .eq(KnowledgeDocDO::getSha256, sha256)
                    .eq(KnowledgeDocDO::getScopeType, scopeType)
                    .eq(KnowledgeDocDO::getScopeId, scopeId)
                    // 最多取一条，避免重复数据导致查询报错。
                    .last("LIMIT 1"));
            // 非 FAILED 的历史文档按幂等处理；FAILED 记录则复用该行重新入库。
            if (existing != null && !KnowledgeDocStatus.FAILED.name().equals(existing.getStatus())) {
                // 本次要求发布且历史文档处于 READY，说明上次可能已经切完别名但没来得及标记发布。
                if (command.publish() && KnowledgeDocStatus.READY.name().equals(existing.getStatus())) {
                    // 上次在“切别名之后、DB 标记 PUBLISHED 之前”失败：staging 已完整写入，
                    // 直接重试发布即可，不去重写 chunk，也不产生新版本。
                    List<KnowledgeDocDO> retryPreviousDocs = previousVersions(
                            existing.getTitle(), existing.getScopeType(), existing.getScopeId(),
                            existing.getVersion(), existing.getId());
                    // 把待归档旧版本的文档 ID 转成字符串列表，供发布流程归档。
                    List<String> retryPreviousIds = retryPreviousDocs.stream()
                            .map(previous -> String.valueOf(previous.getId()))
                            .toList();
                    // 重试发布这个 READY 文档，内部会做幂等判断并切换别名。
                    KnowledgeDocDO published = publish(existing, retryPreviousIds);
                    // 发布成功后把被替代的旧版本文档在数据库中标记为 ARCHIVED。
                    archiveDocs(retryPreviousDocs);
                    // 返回发布后的文档实体。
                    return published;
                }
                // 已发布或本次不要求发布：直接返回已有文档，不重复写入。
                return existing;
            }

            // 原件按内容哈希命名写入对象存储，相同内容复用同一路径。
            String extension = extensionOf(command.file());
            // 对象存储中的相对路径：ai/knowledge/ + sha256 + 原扩展名。
            String relativePath = "ai/knowledge/" + sha256 + "." + extension;
            // 把文件字节流写入对象存储，落盘保存文档原件。
            storageService.write(relativePath, new ByteArrayInputStream(bytes));

            // 计算新版本号并查询将被替代的旧版本；复用的 FAILED 记录需排除自身 ID。
            int version = nextVersion(command, scopeType, scopeId);
            // 查出同标题同范围下版本号更小的历史文档，作为发布成功后要归档的旧版本。
            previousDocs.addAll(previousVersions(
                    titleOf(command), scopeType, scopeId, version,
                    // 复用 FAILED 记录时排除它自己，避免把自身当旧版本归档。
                    existing == null ? null : existing.getId()));
            // 把旧版本文档 ID 转成字符串列表，供发布阶段在索引中归档旧 chunk。
            previousDocIds.addAll(previousDocs.stream()
                    .map(doc -> String.valueOf(doc.getId()))
                    .toList());
            // 记录当前时间，统一用于新建时间、更新时间等字段。
            LocalDateTime now = LocalDateTime.now(clock);
            // 新建文档或复用 FAILED 记录行，回填元数据与状态。
            KnowledgeDocDO doc = existing == null ? new KnowledgeDocDO() : existing;
            // 标题优先取命令里显式传入的，空白时回退为文件名去掉扩展名。
            doc.setTitle(StringUtils.hasText(command.title()) ? command.title().trim() : fileTitle(command.file()));
            // 写入范围类型与范围标识。
            doc.setScopeType(scopeType);
            doc.setScopeId(scopeId);
            // 写入省份、竞赛、届次、学校等范围安全字段。
            doc.setProvinceCode(command.provinceCode());
            doc.setContestId(command.contestId());
            doc.setEditionId(command.editionId());
            doc.setSchoolId(command.schoolId());
            // storageService.type() 为 2 表示 SeaweedFS，其余按本地存储记录。
            doc.setStorageType(storageService.type() == 2 ? "seaweedfs" : "local");
            // 记录对象存储中的原件路径。
            doc.setStoragePath(relativePath);
            // 记录文件内容的 SHA-256 哈希，供后续幂等查询。
            doc.setSha256(sha256);
            // 记录文件字节大小。
            doc.setFileSize((long) bytes.length);
            // 记录原始文件名。
            doc.setOriginalName(command.file().getFileName().toString());
            // 按扩展名设置 MIME 类型：md 用 text/markdown，其余（txt）用 text/plain。
            doc.setMimeType("md".equals(extension) ? "text/markdown" : "text/plain");
            // 记录本次计算出的文档版本号。
            doc.setVersion(version);
            // 初始状态记为 UPLOADED，表示文件已落存储、等待解析。
            doc.setStatus(KnowledgeDocStatus.UPLOADED.name());
            // 写入可选的生效开始与结束时间。
            doc.setEffectiveFrom(command.effectiveFrom());
            doc.setEffectiveTo(command.effectiveTo());
            // 上传人 ID 为空时记为 0，表示离线命令没有真实登录用户。
            doc.setUploadedBy(command.uploadedBy() == null ? 0L : command.uploadedBy());
            // 刷新更新时间。
            doc.setUpdatedAt(now);
            // 没有主键说明是新文档，需要插入；否则是复用 FAILED 记录，走更新。
            if (doc.getId() == null) {
                // 新文档补上创建时间。
                doc.setCreatedAt(now);
                // 插入文档记录，并回填自增主键。
                docMapper.insert(doc);
            } else {
                // 复用已有 FAILED 记录行，按主键更新各字段。
                docMapper.updateById(doc);
            }

            // 按 UTF-8 解析文本并切片；切片为空视为异常，避免生成空文档。
            updateStatus(doc, KnowledgeDocStatus.PARSING);
            // 把文件字节按 UTF-8 解码成文本字符串。
            String text = new String(bytes, StandardCharsets.UTF_8);
            // 调用切片器，按配置的单块大小和重叠字符数把文本切成切片草稿。
            List<KnowledgeChunkDraft> drafts = chunker.chunk(
                    text,
                    properties.getChunkSize(),
                    properties.getChunkOverlap()
            );
            // 切片结果为空说明文档没有有效内容，按异常处理。
            if (drafts.isEmpty()) {
                throw new IllegalStateException("文档切片为空");
            }
            // 切片落库后逐批生成向量。
            List<KnowledgeChunkDO> chunks = saveChunks(doc, drafts);
            // 取出每个切片的正文文本，批量调用 Embedding 生成对应向量列表。
            List<List<Float>> vectors = embed(chunks.stream().map(KnowledgeChunkDO::getContent).toList());
            // 届次范围文档读取届次状态、可见性与主办组织，写入索引安全字段。
            ContestEditionDO edition = doc.getEditionId() == null
                    ? null
                    : editionMapper.selectById(doc.getEditionId());
            // 把文档元数据、切片和向量组装成待写入 ES 的索引文档列表。
            List<KnowledgeIndexDocument> documents = buildIndexDocuments(doc, chunks, vectors, edition);
            // 记录本次写入的 chunkKey，切别名前失败时据此清理 ES 脏数据。
            writtenChunkIds.addAll(documents.stream()
                    .map(KnowledgeIndexDocument::chunkId)
                    .toList());
            // 切片和向量都准备好后，把文档状态推进为 EMBEDDED。
            updateStatus(doc, KnowledgeDocStatus.EMBEDDED);

            // 每次入库写入独立 staging 索引，未发布前不会进入线上别名。
            stagingIndex = indexGateway.createStagingIndex(String.valueOf(doc.getId()));
            // 写入 staging 并做 item/差集校验，失败会抛异常进入清理分支。
            writeAndVerify(stagingIndex, documents);
            // 写入校验通过，文档进入 READY 状态，表示可以发布。
            updateStatus(doc, KnowledgeDocStatus.READY);
            // 命令要求立即发布时才执行发布和旧版本归档。
            if (command.publish()) {
                // 进入发布阶段后失败保留 staging 与已写 chunk，便于直接重试发布。
                cleanupOnFailure[0] = false;
                // 执行发布核心流程：复制快照、标 PUBLISHED、切别名、归档旧版本。
                publishInternal(doc, previousDocIds, stagingIndex);
                // 把被替代的旧版本文档在数据库中标记为 ARCHIVED。
                archiveDocs(previousDocs);
            }
            // 返回入库后的文档实体。
            return doc;
        } catch (BizException exception) {
            // 业务异常直接透传；仅在切别名前清理本次写入的 chunk 与 staging，并尽力标记 FAILED。
            if (cleanupOnFailure[0]) {
                // 切别名前失败，清理本次已写入 staging 的 chunk。
                cleanupWrittenChunks(stagingIndex, writtenChunkIds);
                // 尽力删除本次创建的 staging 索引。
                deleteStagingQuietly(stagingIndex);
            }
            // 尽力把最新文档标记为 FAILED，便于后续复用该行重试。
            markFailedIfPossible(command);
            // 原始业务异常原样抛给调用方。
            throw exception;
        } catch (Exception exception) {
            // 其他异常统一包装为 AI 服务不可用，只记录异常类型，不向前端泄露内部细节。
            if (cleanupOnFailure[0]) {
                // 切别名前失败，清理本次已写入 staging 的 chunk。
                cleanupWrittenChunks(stagingIndex, writtenChunkIds);
                // 尽力删除本次创建的 staging 索引。
                deleteStagingQuietly(stagingIndex);
            }
            // 尽力把最新文档标记为 FAILED。
            markFailedIfPossible(command);
            // 只记录异常类名，避免日志泄露内部细节。
            log.warn("knowledge ingest failed: {}", exception.getClass().getSimpleName());
            // 包装成统一的 AI 服务不可用异常返回给上层。
            throw new BizException(
                    ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                    "知识库入库失败：" + exception.getMessage()
            );
        }
    }

    /**
     * 发布已入库文档，不归档任何旧版本。
     *
     * <p>适用于文档已处于 READY 且没有需要清理的旧版本的场景。</p>
     */
    public KnowledgeDocDO publish(KnowledgeDocDO doc) {
        // 没有旧版本需要归档时，传空列表委托给带旧版本参数的重载方法。
        return publish(doc, List.of());
    }

    /**
     * 发布新版本（单实例发布协调器）：
     * 1. 全局公平锁串行化“复制 live 快照 → 切别名”，避免两个文档各自从旧快照复制后相互覆盖；
     * 2. 快照在锁内、切换前从当前 live 别名实时复制，不使用入库开始时的旧快照；
     * 3. 先标记 staging chunk 为 PUBLISHED，再原子切别名，最后写 DB PUBLISHED；
     * 4. 旧版本先 ARCHIVED 再删除 chunk；归档失败立即把别名回滚到旧索引并报错；
     * 5. 删除旧 chunk/旧索引失败只记录 error，已归档的旧版本不可检索，残留待补偿；
     * 6. 别名已指向同一 staging 时幂等补齐 DB 状态，便于失败后重试。
     */
    public KnowledgeDocDO publish(KnowledgeDocDO doc, Collection<String> previousDocIds) {
        // 按文档 ID 推导该文档专属的 staging 索引名。
        String stagingIndex = indexGateway.stagingIndexName(String.valueOf(doc.getId()));
        // 调用发布核心逻辑，传入待归档旧版本 ID 列表。
        return publishInternal(doc, previousDocIds, stagingIndex);
    }

    /**
     * 发布核心实现：持锁完成快照复制、状态标记、别名切换、旧版本归档与旧索引删除。
     *
     * <p>锁内先校验文档状态必须为 READY 或 PUBLISHED；若 live 别名已指向本文档的 staging 索引，
     * 说明上次已切换成功但数据库状态未落库，此时只幂等补齐旧版本归档与 PUBLISHED 状态，
     * 不重复切换别名或删除物理索引。其他情况先从当前 live 别名复制除本文档外的快照到 staging，
     * 再将 staging 内文档标为 PUBLISHED 并切换别名；旧版本归档失败会回滚别名到旧索引，
     * 删除旧索引失败只记录日志。</p>
     *
     * @throws IllegalStateException 等待锁超时、线程被中断或文档状态不允许发布时抛出
     */
    private KnowledgeDocDO publishInternal(
            KnowledgeDocDO doc,
            Collection<String> previousDocIds,
            String stagingIndex
    ) {
        boolean locked;
        try {
            // 使用公平锁并在限定时间内等待，避免发布线程无限阻塞。
            locked = publishLock.tryLock(PUBLISH_LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            // 等待锁时线程被中断，先恢复中断标记再抛异常。
            Thread.currentThread().interrupt();
            throw new IllegalStateException("发布等待被中断");
        }
        // 超时未拿到锁说明有其他发布正在进行，提示稍后重试。
        if (!locked) {
            throw new IllegalStateException("发布繁忙，请稍后重试");
        }
        try {
            // 只有 READY（待发布）或 PUBLISHED（上次已切别名）允许发布。
            if (!KnowledgeDocStatus.READY.name().equals(doc.getStatus())
                    && !KnowledgeDocStatus.PUBLISHED.name().equals(doc.getStatus())) {
                throw new IllegalStateException("文档状态不允许发布");
            }
            // 读取当前 live 别名指向的物理索引，用于幂等判断以及后续删除/回滚。
            String currentIndex = indexGateway.currentAliasIndex();
            // 判断 live 别名是否已经指向本次 staging 索引，用于处理上次切换后数据库未落库的情况。
            if (stagingIndex.equals(currentIndex)) {
                // 上次已切换成功但 DB 状态未提交：幂等补齐，不重复切换与删除物理索引。
                archivePreviousChunks(stagingIndex, previousDocIds);
                // 补齐数据库里的 PUBLISHED 状态和发布时间。
                markPublished(doc);
                // 返回补齐状态后的文档实体。
                return doc;
            }
            // 关键：从切换瞬间的 live 版本复制，确保持续发布时不会丢失先发布的文档。
            indexGateway.copyFromAlias(stagingIndex, String.valueOf(doc.getId()));
            // 先标记 staging 内文档为 PUBLISHED，检索才可能命中新版本。
            indexGateway.markPublished(stagingIndex, List.of(String.valueOf(doc.getId())));
            // 原子切换别名，使新版本整体对外生效。
            indexGateway.switchAliasTo(stagingIndex);
            try {
                // 切换成功后归档并删除旧版本；失败则回滚别名。
                archivePreviousChunks(stagingIndex, previousDocIds);
            } catch (Exception exception) {
                // 旧版本未归档会导致新旧规则同时可检索：回滚别名到旧索引，保持旧版本可用。
                rollbackAlias(currentIndex);
                // 回滚后抛出异常，告知调用方本次发布失败。
                throw new IllegalStateException("旧版本归档失败，已回滚别名", exception);
            }
            // 旧索引已无别名指向，删除失败不影响线上检索，只记录孤儿索引待补偿。
            deletePreviousIndex(currentIndex, stagingIndex);
            // 最后写数据库 PUBLISHED 状态；此步失败可由后续重试通过别名幂等补齐。
            markPublished(doc);
            // 返回状态已更新为 PUBLISHED 的文档实体。
            return doc;
        } finally {
            // 无论发布成功还是失败，都释放发布锁。
            publishLock.unlock();
        }
    }

    /**
     * 旧版本先归档再删除：归档成功后旧版本立即不可检索，删除失败也不会与新版本混用。
     */
    private void archivePreviousChunks(String index, Collection<String> previousDocIds) {
        // 没有旧版本 ID 时无需归档，直接返回。
        if (previousDocIds == null || previousDocIds.isEmpty()) {
            return;
        }
        // 先改状态为 ARCHIVED，确保后续删除失败时旧版本也不可检索。
        indexGateway.markArchived(index, previousDocIds);
        try {
            // 尝试按 doc_id 删除已归档的旧版本 chunk。
            indexGateway.deleteByDocIds(index, previousDocIds);
        } catch (Exception exception) {
            // 已归档，旧版本不可检索；残留 chunk 记 error 供人工或巡检补偿。
            log.error("delete archived chunks failed, docIds={} (archived, waiting for compensation)",
                    previousDocIds, exception);
        }
    }

    /**
     * 把 live 别名切回旧索引；旧索引为空时跳过，切换失败只记录错误，避免掩盖原始异常。
     */
    private void rollbackAlias(String currentIndex) {
        // 之前没有 live 索引时没有可回滚目标，直接返回。
        if (currentIndex == null) {
            return;
        }
        try {
            // 把 live 别名重新切回旧索引，保证线上仍指向旧版本。
            indexGateway.switchAliasTo(currentIndex);
        } catch (Exception exception) {
            // 回滚失败只记录错误日志，避免掩盖触发回滚的原始异常。
            log.error("rollback alias failed, previous index={}", currentIndex, exception);
        }
    }

    /**
     * 删除旧物理索引；旧索引为空或与 staging 相同则跳过，失败只记录日志。
     */
    private void deletePreviousIndex(String currentIndex, String stagingIndex) {
        // 旧索引为空或与新索引相同时，没有需要删除的目标，直接返回。
        if (currentIndex == null || currentIndex.equals(stagingIndex)) {
            return;
        }
        try {
            // 删除已经不再被别名指向的旧物理索引。
            indexGateway.deleteIndex(currentIndex);
        } catch (Exception exception) {
            // 补偿：确认新别名可检索后，按日志中的 orphan index 名手工删除。
            log.error("delete previous index failed, orphan index={}", currentIndex, exception);
        }
    }

    /**
     * 把文档状态更新为 PUBLISHED 并写入发布时间与更新时间。
     */
    private void markPublished(KnowledgeDocDO doc) {
        // 把文档状态设为 PUBLISHED，表示已对外发布。
        doc.setStatus(KnowledgeDocStatus.PUBLISHED.name());
        // 记录首次发布时间为当前时间。
        doc.setPublishedAt(LocalDateTime.now(clock));
        // 同步刷新更新时间。
        doc.setUpdatedAt(LocalDateTime.now(clock));
        // 按主键把最新状态写回数据库。
        docMapper.updateById(doc);
    }

    /**
     * 将上一版本文档逐条置为 ARCHIVED；跳过无 ID 或已归档的记录。
     */
    private void archiveDocs(List<KnowledgeDocDO> previousDocs) {
        // 逐个处理需要归档的旧版本文档。
        for (KnowledgeDocDO previous : previousDocs) {
            // 没有主键或已经处于 ARCHIVED 状态的记录无需重复处理。
            if (previous.getId() == null
                    || KnowledgeDocStatus.ARCHIVED.name().equals(previous.getStatus())) {
                continue;
            }
            // 把旧版本状态改为 ARCHIVED，表示已被新版本替代。
            previous.setStatus(KnowledgeDocStatus.ARCHIVED.name());
            // 刷新旧版本的更新时间。
            previous.setUpdatedAt(LocalDateTime.now(clock));
            // 按主键把归档状态写回数据库。
            docMapper.updateById(previous);
        }
    }

    /**
     * 清理失败入库已写入 staging 的 chunk；索引为空或集合为空时跳过，清理失败只告警。
     */
    private void cleanupWrittenChunks(String index, Set<String> writtenChunkIds) {
        // staging 索引尚未创建或没有写入过 chunk 时无需清理，直接返回。
        if (index == null || writtenChunkIds.isEmpty()) {
            return;
        }
        try {
            // 按 chunkId 批量删除本次已写入 staging 的 chunk。
            indexGateway.deleteByChunkIds(index, writtenChunkIds);
        } catch (Exception exception) {
            // 清理失败只记录告警，不能掩盖导致入库失败的原始异常。
            log.warn("cleanup failed knowledge chunks error: {}", exception.getClass().getSimpleName());
        }
    }

    /**
     * 尽力删除 staging 索引，失败只告警，不掩盖入库原始异常。
     */
    private void deleteStagingQuietly(String stagingIndex) {
        // 还没有创建过 staging 索引时没有可删除对象，直接返回。
        if (stagingIndex == null) {
            return;
        }
        try {
            // 尝试删除本次创建的 staging 物理索引。
            indexGateway.deleteIndex(stagingIndex);
        } catch (Exception exception) {
            // 删除失败只记录告警，避免覆盖主流程抛出的异常。
            log.warn("cleanup failed staging index error: {}", exception.getClass().getSimpleName());
        }
    }

    /**
     * 写入 staging 索引并做一致性校验。
     *
     * <p>先 bulk 写入；若存在失败 item，仅对失败 chunk 重试一次，重试仍失败则抛异常。
     * 随后按期望 chunkId 集合做 {@code _id} 差集校验，缺失或多余都视为写入不一致。</p>
     */
    private void writeAndVerify(String index, List<KnowledgeIndexDocument> documents) {
        // 先把全部索引文档批量写入 staging 索引。
        BulkIndexResult result = indexGateway.bulkIndex(index, documents);
        // 有 item 写入失败时进入一次重试逻辑。
        if (!result.success()) {
            // 仅重试失败的 chunk，避免重复写入已成功项。
            Set<String> failed = Set.copyOf(result.failedIds());
            // 从原始文档列表中筛出写入失败的文档作为重试批次。
            List<KnowledgeIndexDocument> retry = documents.stream()
                    .filter(document -> failed.contains(document.chunkId()))
                    .toList();
            // 失败集合非空却筛不出重试文档，说明结果异常，直接抛错。
            if (retry.isEmpty()) {
                throw new IllegalStateException("ES bulk 写入失败");
            }
            // 只对失败的 chunk 再批量写入一次。
            BulkIndexResult retryResult = indexGateway.bulkIndex(index, retry);
            // 重试后仍有失败项则抛出异常，由上层清理并报错。
            if (!retryResult.success()) {
                throw new IllegalStateException("ES bulk 差集重试失败: " + retryResult.failedIds());
            }
        }
        // 差集校验：索引中的 _id 集合必须与期望集合完全一致。
        Set<String> expectedIds = documents.stream()
                .map(KnowledgeIndexDocument::chunkId)
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        // 向 ES 查询实际存在的 _id，与期望集合比对出缺失和多余项。
        IndexVerifyResult verify = indexGateway.verifyIds(index, expectedIds);
        // 存在缺失或多余 ID 都说明写入不完整或混入脏数据。
        if (!verify.consistent()) {
            throw new IllegalStateException("ES 写入校验不一致，缺失=" + verify.missingIds()
                    + "，多余=" + verify.extraIds());
        }
    }

    /**
     * 保存文档当前版本的全部切片。
     *
     * <p>先按 docId + docVersion 删除同版本旧切片，保证重复执行幂等；再逐条插入草稿并回填主键。</p>
     */
    private List<KnowledgeChunkDO> saveChunks(KnowledgeDocDO doc, List<KnowledgeChunkDraft> drafts) {
        // 先按 docId + docVersion 删除同版本旧切片，保证重复执行不会产生重复数据。
        chunkMapper.delete(Wrappers.<KnowledgeChunkDO>lambdaQuery()
                // 删除条件一：切片所属文档 ID 相同。
                .eq(KnowledgeChunkDO::getDocId, doc.getId())
                // 删除条件二：切片所属文档版本号相同。
                .eq(KnowledgeChunkDO::getDocVersion, doc.getVersion()));
        // 取当前时间，统一作为本批切片的创建时间。
        LocalDateTime now = LocalDateTime.now(clock);
        // 收集本次保存后的切片实体，供后续向量化和组装索引文档使用。
        List<KnowledgeChunkDO> saved = new ArrayList<>();
        // 逐个把切片草稿转换成数据库实体并插入。
        for (KnowledgeChunkDraft draft : drafts) {
            // 创建切片实体对象。
            KnowledgeChunkDO chunk = new KnowledgeChunkDO();
            // 写入所属文档 ID 与文档版本号。
            chunk.setDocId(doc.getId());
            chunk.setDocVersion(doc.getVersion());
            // 写入切片序号、章节路径和页码。
            chunk.setChunkNo(draft.chunkNo());
            chunk.setSectionPath(draft.sectionPath());
            chunk.setPageNo(draft.pageNo());
            // 写入切片正文和估算的 token 数。
            chunk.setContent(draft.content());
            chunk.setTokenCount(draft.tokenCount());
            // 写入创建时间。
            chunk.setCreatedAt(now);
            // 插入切片表，并回填自增主键。
            chunkMapper.insert(chunk);
            // 把保存后的切片加入结果列表，保持与草稿相同顺序。
            saved.add(chunk);
        }
        // 返回按顺序保存好的切片列表。
        return saved;
    }

    /**
     * 分批调用 Embedding 服务，把文本列表转换为与输入顺序一致的向量列表。
     *
     * <p>每批最多 {@value #EMBED_BATCH_SIZE} 条；返回数量与批次不一致时抛异常，
     * 防止向量与切片错位。</p>
     */
    private List<List<Float>> embed(List<String> texts) {
        // 收集所有批次的向量结果，保持与输入文本相同顺序。
        List<List<Float>> result = new ArrayList<>();
        // 按每批最多 EMBED_BATCH_SIZE 条切片分批处理。
        for (int start = 0; start < texts.size(); start += EMBED_BATCH_SIZE) {
            // 截取当前批次的文本子列表，末尾不足一批时自动截到列表末尾。
            List<String> batch = texts.subList(start, Math.min(texts.size(), start + EMBED_BATCH_SIZE));
            // 调用 Embedding 客户端把这一批文本转成向量。
            List<float[]> vectors = embeddingClient.embed(batch);
            // 返回数量与输入条数不一致会导致向量与切片错位，直接抛异常。
            if (vectors.size() != batch.size()) {
                throw new IllegalStateException("Embedding 返回数量不匹配");
            }
            // 逐个把 float[] 向量转换成 List<Float>，便于写入 ES。
            for (float[] vector : vectors) {
                // 创建与向量长度一致的 Float 列表。
                List<Float> values = new ArrayList<>(vector.length);
                // 把原始 float 数组逐个装箱加入列表。
                for (float value : vector) {
                    values.add(value);
                }
                // 把当前向量加入总结果。
                result.add(values);
            }
        }
        // 返回与输入顺序一致的向量列表。
        return result;
    }

    /**
     * 把文档、切片和向量组装为 ES 索引文档列表，并写入范围安全字段。
     *
     * <p>chunkId 使用 {@link KnowledgeChunkDO#chunkKey()}，确保同一版本重复写入幂等覆盖。</p>
     */
    private List<KnowledgeIndexDocument> buildIndexDocuments(
            KnowledgeDocDO doc,
            List<KnowledgeChunkDO> chunks,
            List<List<Float>> vectors,
            ContestEditionDO edition
    ) {
        // 先根据文档范围与关联届次推导索引安全字段。
        SecurityFields security = securityFields(doc, edition);
        // 收集最终要写入 ES 的索引文档。
        List<KnowledgeIndexDocument> documents = new ArrayList<>();
        // 按下标遍历切片，保证每个切片取到对应位置的向量。
        for (int index = 0; index < chunks.size(); index++) {
            // 取出当前切片实体。
            KnowledgeChunkDO chunk = chunks.get(index);
            // 组装一条 ES 索引文档，把切片内容、向量和范围安全字段一起写入。
            documents.add(new KnowledgeIndexDocument(
                    // chunkKey 作为 ES 文档 _id，重复写入同一切片会幂等覆盖。
                    chunk.chunkKey(),
                    // 所属文档 ID 的字符串形式。
                    String.valueOf(doc.getId()),
                    // 文档版本号。
                    doc.getVersion(),
                    // 切片序号。
                    chunk.getChunkNo(),
                    // 文档标题。
                    doc.getTitle(),
                    // 切片章节路径。
                    chunk.getSectionPath(),
                    // 页码，MD/TXT 切片为 null。
                    chunk.getPageNo(),
                    // 切片正文。
                    chunk.getContent(),
                    // 与当前切片对应的向量。
                    vectors.get(index),
                    // 范围类型，用于可见性过滤。
                    doc.getScopeType(),
                    // 省份编码安全字段，来自前面推导出的安全字段。
                    security.provinceCode(),
                    // 竞赛 ID 字符串，没有则为 null。
                    doc.getContestId() == null ? null : String.valueOf(doc.getContestId()),
                    // 届次 ID 字符串，没有则为 null。
                    doc.getEditionId() == null ? null : String.valueOf(doc.getEditionId()),
                    // 学校 ID 字符串安全字段。
                    security.schoolId(),
                    // 主办组织 ID 字符串安全字段。
                    security.ownerOrgId(),
                    // 文档状态安全字段，检索只保留 PUBLISHED。
                    security.status(),
                    // 可见性安全字段。
                    security.visibility(),
                    // 生效开始时间的 ISO 字符串，没有则为 null。
                    doc.getEffectiveFrom() == null ? null : doc.getEffectiveFrom().toString(),
                    // 生效结束时间的 ISO 字符串，没有则为 null。
                    doc.getEffectiveTo() == null ? null : doc.getEffectiveTo().toString()
            ));
        }
        // 返回组装好的索引文档列表。
        return documents;
    }

    /**
     * 根据文档范围推导写入索引的安全字段。
     *
     * <p>GLOBAL 固定为 READY/PUBLIC；PROVINCE 与 SCHOOL 使用文档自身省份与学校；
     * CONTEST/EDITION 优先取关联届次的真实状态、可见性、省份、学校与主办组织；
     * 找不到届次时返回 PUBLISHING 状态，使其在届次信息补齐前不可被检索。</p>
     */
    private SecurityFields securityFields(KnowledgeDocDO doc, ContestEditionDO edition) {
        // 解析文档的范围类型枚举，后续按类型分支推导安全字段。
        KnowledgeScopeType type = KnowledgeScopeType.parse(doc.getScopeType());
        // GLOBAL 文档对所有登录用户公开。
        if (type == KnowledgeScopeType.GLOBAL) {
            // 全局文档：状态 READY、可见性 PUBLIC，不绑定省份、学校和主办组织。
            return new SecurityFields("READY", "PUBLIC", null, null, null);
        }
        // 省级文档：状态 READY、可见性 PROVINCE，带上文档省份和可选学校。
        if (type == KnowledgeScopeType.PROVINCE) {
            return new SecurityFields(
                    "READY",
                    "PROVINCE",
                    doc.getProvinceCode(),
                    doc.getSchoolId() == null ? null : String.valueOf(doc.getSchoolId()),
                    null
            );
        }
        // 校级文档：状态 READY、可见性 SCHOOL，带上文档省份和学校。
        if (type == KnowledgeScopeType.SCHOOL) {
            return new SecurityFields(
                    "READY",
                    "SCHOOL",
                    doc.getProvinceCode(),
                    doc.getSchoolId() == null ? null : String.valueOf(doc.getSchoolId()),
                    null
            );
        }
        // CONTEST/EDITION 文档复用届次的状态、可见性、省份、学校与主办组织。
        if (edition != null) {
            // 把届次数据库状态转成枚举名，并复制届次的可见性、省份、学校、主办组织。
            return new SecurityFields(
                    EditionStatus.fromDatabaseValue(edition.getStatus()).name(),
                    edition.getVisibility(),
                    edition.getProvinceCode(),
                    edition.getSchoolId() == null ? null : String.valueOf(edition.getSchoolId()),
                    edition.getOwnerOrgId() == null ? null : String.valueOf(edition.getOwnerOrgId())
            );
        }
        // 找不到届次时状态为 PUBLISHING，不会被只保留 PUBLISHED 的检索过滤命中。
        return new SecurityFields("PUBLISHING", "PUBLIC", null, null, null);
    }

    /**
     * 计算同一标题+范围下的下一个版本号；没有历史记录时从 1 开始。
     */
    private int nextVersion(KnowledgeIngestCommand command, String scopeType, String scopeId) {
        // 查询同标题同范围下版本号最大的一条文档记录。
        KnowledgeDocDO latest = docMapper.selectOne(Wrappers.<KnowledgeDocDO>lambdaQuery()
                // 标题条件：与本次入库解析出的标题一致。
                .eq(KnowledgeDocDO::getTitle, titleOf(command))
                // 范围类型条件：同一范围类型内递增版本。
                .eq(KnowledgeDocDO::getScopeType, scopeType)
                // 范围标识条件：同一范围对象内递增版本。
                .eq(KnowledgeDocDO::getScopeId, scopeId)
                // 按版本号倒序，保证取到的是最新版本。
                .orderByDesc(KnowledgeDocDO::getVersion)
                // 只取一条记录即可。
                .last("LIMIT 1"));
        // 没有历史版本（或版本号为空）时从 1 开始，否则在当前最大版本上加 1。
        return latest == null || latest.getVersion() == null ? 1 : latest.getVersion() + 1;
    }

    /**
     * 查询同标题+范围下版本号小于当前版本的历史文档，排除当前文档自身。
     *
     * <p>currentVersion 不大于 1 时直接返回空列表，避免无意义查询。</p>
     */
    private List<KnowledgeDocDO> previousVersions(
            String title,
            String scopeType,
            String scopeId,
            int currentVersion,
            Long excludeDocId
    ) {
        // 当前版本号不大于 1 时不存在更早版本，直接返回空列表，避免无意义查询。
        if (currentVersion <= 1) {
            return List.of();
        }
        // 查询同标题同范围下版本号小于当前版本的所有历史文档。
        List<KnowledgeDocDO> old = docMapper.selectList(Wrappers.<KnowledgeDocDO>lambdaQuery()
                // 标题做去空白后再匹配，兼容带首尾空格的标题。
                .eq(KnowledgeDocDO::getTitle, StringUtils.hasText(title) ? title.trim() : title)
                // 范围类型必须相同。
                .eq(KnowledgeDocDO::getScopeType, scopeType)
                // 范围标识必须相同。
                .eq(KnowledgeDocDO::getScopeId, scopeId)
                // 只取版本号严格小于当前版本的历史记录。
                .lt(KnowledgeDocDO::getVersion, currentVersion));
        // 过滤掉无主键或就是当前文档自身的记录，返回真正的旧版本列表。
        return old.stream()
                .filter(doc -> doc.getId() != null && !doc.getId().equals(excludeDocId))
                .toList();
    }

    /**
     * 更新文档状态并同步刷新更新时间。
     */
    private void updateStatus(KnowledgeDocDO doc, KnowledgeDocStatus status) {
        // 把文档状态改成传入的状态枚举名称。
        doc.setStatus(status.name());
        // 同步刷新更新时间。
        doc.setUpdatedAt(LocalDateTime.now(clock));
        // 按主键把状态写回数据库。
        docMapper.updateById(doc);
    }

    /**
     * 入库失败后尽力把该标题+范围的最新文档标记为 FAILED。
     *
     * <p>已发布文档不会被降级；查询或更新异常被忽略，避免掩盖原始错误。</p>
     */
    private void markFailedIfPossible(KnowledgeIngestCommand command) {
        try {
            // 先解析出命令对应的文档标题。
            String title = titleOf(command);
            // 查询同标题同范围下版本号最大的一条文档记录。
            KnowledgeDocDO latest = docMapper.selectOne(Wrappers.<KnowledgeDocDO>lambdaQuery()
                    // 标题条件。
                    .eq(KnowledgeDocDO::getTitle, title)
                    // 范围类型统一转成大写后再匹配数据库中的枚举名。
                    .eq(KnowledgeDocDO::getScopeType, command.scopeType().toUpperCase(Locale.ROOT))
                    // 范围标识按同一范围类型归一化后再匹配。
                    .eq(KnowledgeDocDO::getScopeId, normalizeScopeId(command, command.scopeType().toUpperCase(Locale.ROOT)))
                    // 按版本号倒序取最新一条。
                    .orderByDesc(KnowledgeDocDO::getVersion)
                    // 只取一条记录。
                    .last("LIMIT 1"));
            // 只把非 PUBLISHED 的最新文档降级为 FAILED，已发布文档不降级。
            if (latest != null && !KnowledgeDocStatus.PUBLISHED.name().equals(latest.getStatus())) {
                // 把最新文档状态标记为 FAILED，便于下次入库复用该行。
                updateStatus(latest, KnowledgeDocStatus.FAILED);
            }
        } catch (Exception ignored) {
            // 失败标记不影响主流程返回原始错误
        }
    }

    /**
     * 校验命令参数：文件必须存在且为普通文件，扩展名只允许 md/txt。
     */
    private void validate(KnowledgeIngestCommand command) {
        // 命令为空、文件路径为空或文件不是普通文件时，按参数错误拒绝。
        if (command == null || command.file() == null || !Files.isRegularFile(command.file())) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "知识库文件不存在");
        }
        // 取文件扩展名并统一转成小写。
        String extension = extensionOf(command.file());
        // 扩展名不是 md 也不是 txt 时拒绝，v1 只支持这两种格式。
        if (!"md".equals(extension) && !"txt".equals(extension)) {
            throw new BizException(
                    ErrorCode.INVALID_PARAM.getCode(),
                    "v1 只支持 MD/TXT 知识库文档"
            );
        }
    }

    /** 取文件名中最后一个点之后的扩展名并转小写；无扩展名返回空串。 */
    private static String extensionOf(java.nio.file.Path file) {
        // 取文件名（含扩展名）并转成字符串。
        String name = file.getFileName().toString();
        // 找到最后一个点的位置，用来截取扩展名。
        int index = name.lastIndexOf('.');
        // 没有点说明没有扩展名返回空串，否则取点后部分并转成小写。
        return index < 0 ? "" : name.substring(index + 1).toLowerCase(Locale.ROOT);
    }

    /** 取命令标题（去除首尾空白），为空时回退为文件名去掉扩展名。 */
    private static String titleOf(KnowledgeIngestCommand command) {
        // 命令标题非空白时用去空白后的标题，否则回退为文件名去掉扩展名。
        return StringUtils.hasText(command.title()) ? command.title().trim() : fileTitle(command.file());
    }

    /** 取文件名去掉最后一个扩展名部分作为默认标题。 */
    private static String fileTitle(java.nio.file.Path file) {
        // 取文件名（含扩展名）并转成字符串。
        String name = file.getFileName().toString();
        // 找到最后一个点的位置，用来截掉扩展名。
        int index = name.lastIndexOf('.');
        // 没有点就直接用整个文件名，否则只取点之前的部分作为标题。
        return index < 0 ? name : name.substring(0, index);
    }

    /**
     * 按范围类型归一化 scopeId：GLOBAL 固定为 "0"，其余范围取对应字段并去除空白。
     *
     * @throws BizException 对应范围字段缺失时抛出参数错误
     */
    private static String normalizeScopeId(KnowledgeIngestCommand command, String scopeType) {
        // 解析范围类型枚举，后续按枚举分支取值。
        KnowledgeScopeType type = KnowledgeScopeType.parse(scopeType);
        // 按范围类型决定 scopeId 从命令的哪个字段取值。
        return switch (type) {
            // GLOBAL 范围没有具体对象，scopeId 固定为 "0"。
            case GLOBAL -> "0";
            // PROVINCE 范围取省份编码，并校验非空。
            case PROVINCE -> requireScopeId(command.provinceCode(), "PROVINCE");
            // CONTEST 范围取竞赛 ID 字符串，并校验非空。
            case CONTEST -> requireScopeId(command.contestId() == null ? null : String.valueOf(command.contestId()), "CONTEST");
            // EDITION 范围取届次 ID 字符串，并校验非空。
            case EDITION -> requireScopeId(command.editionId() == null ? null : String.valueOf(command.editionId()), "EDITION");
            // SCHOOL 范围取学校 ID 字符串，并校验非空。
            case SCHOOL -> requireScopeId(command.schoolId() == null ? null : String.valueOf(command.schoolId()), "SCHOOL");
        };
    }

    /**
     * 校验并返回非空范围标识；缺失时抛出参数错误。
     */
    private static String requireScopeId(String value, String scope) {
        // 范围标识为空或全是空白时，抛出参数错误提示缺少 scope_id。
        if (!StringUtils.hasText(value)) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), scope + " 范围必须提供 scope_id");
        }
        // 返回去掉首尾空白后的范围标识。
        return value.trim();
    }

    /** 计算字节内容的 SHA-256 十六进制摘要。 */
    private static String sha256(byte[] bytes) throws Exception {
        // 获取 SHA-256 摘要算法实例。
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        // 对文件字节计算摘要，并转成十六进制字符串返回。
        return HexFormat.of().formatHex(digest.digest(bytes));
    }

    /**
     * 写入索引文档的安全字段快照。
     *
     * @param status       文档状态，检索只保留 PUBLISHED
     * @param visibility   可见性标记
     * @param provinceCode 省份编码
     * @param schoolId     学校 ID 字符串
     * @param ownerOrgId   主办组织 ID 字符串
     */
    private record SecurityFields(
            String status,
            String visibility,
            String provinceCode,
            String schoolId,
            String ownerOrgId
    ) {
    }
}
