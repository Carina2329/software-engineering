package com.campus.contest.searchsync.state;

import com.campus.contest.searchsync.elasticsearch.JsonSupport;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

public final class AtomicJsonSyncStateStore implements SyncStateStore {

    private final Path stateFile;
    private final ObjectMapper mapper;

    public AtomicJsonSyncStateStore(Path stateFile) {
        this.stateFile = stateFile.toAbsolutePath().normalize();
        this.mapper = JsonSupport.mapper();
    }

    @Override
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
