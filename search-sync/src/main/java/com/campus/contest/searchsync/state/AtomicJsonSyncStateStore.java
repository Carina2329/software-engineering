package com.campus.contest.searchsync.state;

import com.campus.contest.searchsync.elasticsearch.JsonSupport;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/**
 * 使用同目录临时文件 + 原子移动保存 checkpoint。
 *
 * <p>checkpoint 是断点恢复和审计的核心数据，不能直接覆盖正式文件后才发现
 * 磁盘写入失败；原子移动保证正式文件要么是旧版本，要么是完整新版本。</p>
 */
public final class AtomicJsonSyncStateStore implements SyncStateStore {

    /** checkpoint 正式文件的规范化绝对路径。 */
    private final Path stateFile;
    /** 与 ES 文档一致的 JSON 配置，用于读写 SyncCheckpoint。 */
    private final ObjectMapper mapper;

    public AtomicJsonSyncStateStore(Path stateFile) {
        this.stateFile = stateFile.toAbsolutePath().normalize();
        this.mapper = JsonSupport.mapper();
    }

    @Override
    /** 读取并校验 checkpoint 版本；文件不存在表示首次运行。 */
    public Optional<SyncCheckpoint> load() {
        if (!Files.exists(stateFile)) {
            return Optional.empty();
        }
        try {
            SyncCheckpoint checkpoint = mapper.readValue(stateFile.toFile(), SyncCheckpoint.class);
            if (checkpoint.version() != SyncCheckpoint.CURRENT_VERSION) {
                throw new IllegalStateException(
                        "Unsupported sync checkpoint version: " + checkpoint.version()
                );
            }
            return Optional.of(checkpoint);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to read sync checkpoint " + stateFile, exception);
        }
    }

    @Override
    /**
     * 先写 .tmp，再原子替换正式 JSON。
     * 不支持 ATOMIC_MOVE 的文件系统退化为 REPLACE_EXISTING 移动。
     */
    public void save(SyncCheckpoint checkpoint) {
        Path parent = stateFile.getParent();
        Path temporary = stateFile.resolveSibling(stateFile.getFileName() + ".tmp");
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            mapper.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), checkpoint);
            moveAtomically(temporary, stateFile);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to persist sync checkpoint " + stateFile, exception);
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
                // A stale temporary file is harmless; the next save replaces it.
            }
        }
    }

    /** 优先使用文件系统原子移动；失败后走普通替换。 */
    /**
     * 原子替换 checkpoint 文件。
     *
     * <p>优先使用 ATOMIC_MOVE；某些文件系统不支持时退化为 REPLACE_EXISTING。
     * 这样进程崩溃时不会读到部分写入的 JSON。</p>
     */
    private void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(
                    source,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
            );
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
