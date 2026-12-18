package com.campus.contest.module.system.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.contest.module.system.entity.SysDictItemDO;
import com.campus.contest.module.system.entity.SysDictTypeDO;
import com.campus.contest.module.system.mapper.SysDictItemMapper;
import com.campus.contest.module.system.mapper.SysDictTypeMapper;
import com.campus.contest.module.system.service.DictionaryQueryService.DictionaryItem;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * 字典快照的 Redis 缓存读写组件。
 *
 * <p>缓存只做查询加速，Redis 读写异常时由调用方回源 MySQL，不改变原字典查询结果。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DictionarySnapshotCache {

    static final String SNAPSHOT_KEY_PREFIX = "cache:dict:snapshot:";
    static final String LOAD_LOCK_KEY_PREFIX = "cache:dict:lock:";
    static final int SNAPSHOT_SCHEMA_VERSION = 1;
    static final Duration NEGATIVE_TTL = Duration.ofSeconds(30);
    static final Duration LOAD_LOCK_TTL = Duration.ofSeconds(15);
    static final Duration WAIT_TIMEOUT = Duration.ofSeconds(2);
    static final Duration WAIT_INTERVAL = Duration.ofMillis(50);
    static final long NORMAL_TTL_MIN_SECONDS = 270;
    static final long NORMAL_TTL_MAX_OFFSET_SECONDS = 60;

    private static final Pattern DICT_CODE_PATTERN = Pattern.compile("[A-Za-z0-9_.:-]{1,32}");
    private static final RedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """,
            Long.class
    );

    private final SysDictTypeMapper dictTypeMapper;
    private final SysDictItemMapper dictItemMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public DictionarySnapshot getSnapshot(String dictCode) {
        String normalizedCode = normalizeDictCode(dictCode);
        if (normalizedCode == null) {
            return DictionarySnapshot.missing();
        }

        LookupResult cached = readSnapshot(normalizedCode);
        if (cached.state() == LookupState.HIT) {
            return cached.snapshot();
        }
        if (cached.state() == LookupState.UNAVAILABLE) {
            return loadFromDatabase(normalizedCode);
        }
        return loadWithSingleFlight(normalizedCode);
    }

    /**
     * 删除指定字典快照。未来的字典修改接口应在 MySQL 事务提交成功后调用。
     */
    public void evict(String dictCode) {
        String normalizedCode = normalizeDictCode(dictCode);
        if (normalizedCode == null) {
            return;
        }
        deleteSnapshotKey(normalizedCode);
    }

    private DictionarySnapshot loadWithSingleFlight(String dictCode) {
        String lockKey = lockKey(dictCode);
        String token = UUID.randomUUID().toString();
        Boolean locked;
        try {
            locked = redisTemplate.opsForValue().setIfAbsent(lockKey, token, LOAD_LOCK_TTL);
        } catch (DataAccessException exception) {
            log.warn(
                    "字典缓存加载锁不可用，回退数据库: dictCode={}, error={}",
                    dictCode,
                    exception.getClass().getSimpleName()
            );
            return loadFromDatabase(dictCode);
        }
        if (locked == null) {
            log.warn("字典缓存加载锁结果异常，回退数据库: dictCode={}", dictCode);
            return loadFromDatabase(dictCode);
        }
        if (!locked) {
            return waitForSnapshot(dictCode);
        }

        try {
            LookupResult recheck = readSnapshot(dictCode);
            if (recheck.state() == LookupState.HIT) {
                return recheck.snapshot();
            }
            if (recheck.state() == LookupState.UNAVAILABLE) {
                return loadFromDatabase(dictCode);
            }

            DictionarySnapshot loaded = loadFromDatabase(dictCode);
            writeSnapshot(dictCode, loaded);
            return loaded;
        } finally {
            releaseLock(lockKey, token);
        }
    }

    private DictionarySnapshot waitForSnapshot(String dictCode) {
        long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
        while (true) {
            LookupResult cached = readSnapshot(dictCode);
            if (cached.state() == LookupState.HIT) {
                return cached.snapshot();
            }
            if (cached.state() == LookupState.UNAVAILABLE) {
                return loadFromDatabase(dictCode);
            }

            long remainingNanos = deadline - System.nanoTime();
            if (remainingNanos <= 0) {
                return loadFromDatabase(dictCode);
            }
            long sleepMillis = Math.min(
                    WAIT_INTERVAL.toMillis(),
                    Math.max(1L, Duration.ofNanos(remainingNanos).toMillis())
            );
            try {
                Thread.sleep(sleepMillis);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return loadFromDatabase(dictCode);
            }
        }
    }

    private LookupResult readSnapshot(String dictCode) {
        String key = snapshotKey(dictCode);
        String payload;
        try {
            payload = redisTemplate.opsForValue().get(key);
        } catch (DataAccessException exception) {
            log.warn(
                    "字典缓存读取失败，回退数据库: dictCode={}, error={}",
                    dictCode,
                    exception.getClass().getSimpleName()
            );
            return LookupResult.unavailable();
        }
        if (payload == null) {
            return LookupResult.miss();
        }

        Optional<DictionarySnapshot> decoded = decodeSnapshot(payload);
        if (decoded.isEmpty()) {
            log.warn("字典缓存内容无效，删除后回源数据库: dictCode={}", dictCode);
            deleteSnapshotKey(dictCode);
            return LookupResult.miss();
        }
        return LookupResult.hit(decoded.get());
    }

    private Optional<DictionarySnapshot> decodeSnapshot(String payload) {
        try {
            CachedSnapshot cached = objectMapper.readValue(payload, CachedSnapshot.class);
            if (cached == null
                    || !Integer.valueOf(SNAPSHOT_SCHEMA_VERSION).equals(cached.schemaVersion())
                    || cached.exists() == null
                    || cached.enabledItems() == null
                    || cached.displayNames() == null) {
                return Optional.empty();
            }
            if (!cached.exists()
                    && (!cached.enabledItems().isEmpty() || !cached.displayNames().isEmpty())) {
                return Optional.empty();
            }

            List<DictionaryItem> enabledItems = new ArrayList<>();
            for (CachedItem item : cached.enabledItems()) {
                if (item == null
                        || item.id() == null
                        || item.code() == null
                        || item.name() == null
                        || item.sortNo() == null) {
                    return Optional.empty();
                }
                enabledItems.add(new DictionaryItem(
                        item.id(),
                        item.code(),
                        item.name(),
                        item.sortNo()
                ));
            }

            Map<String, String> displayNames = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : cached.displayNames().entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    return Optional.empty();
                }
                displayNames.put(entry.getKey(), entry.getValue());
            }
            return Optional.of(new DictionarySnapshot(cached.exists(), enabledItems, displayNames));
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    private void writeSnapshot(String dictCode, DictionarySnapshot snapshot) {
        Duration ttl = snapshot.exists() ? nextNormalTtl() : NEGATIVE_TTL;
        try {
            String payload = objectMapper.writeValueAsString(new CachedSnapshot(
                    SNAPSHOT_SCHEMA_VERSION,
                    snapshot.exists(),
                    snapshot.enabledItems().stream()
                            .map(item -> new CachedItem(
                                    item.id(),
                                    item.code(),
                                    item.name(),
                                    item.sortNo()
                            ))
                            .toList(),
                    snapshot.displayNames()
            ));
            redisTemplate.opsForValue().set(snapshotKey(dictCode), payload, ttl);
        } catch (DataAccessException | JsonProcessingException exception) {
            log.warn(
                    "字典缓存写入失败，本次直接返回数据库结果: dictCode={}, error={}",
                    dictCode,
                    exception.getClass().getSimpleName()
            );
        }
    }

    private DictionarySnapshot loadFromDatabase(String dictCode) {
        List<SysDictTypeDO> types = dictTypeMapper.selectList(
                new LambdaQueryWrapper<SysDictTypeDO>()
                        .eq(SysDictTypeDO::getDictCode, dictCode)
                        .orderByAsc(SysDictTypeDO::getId)
        );
        if (types == null || types.isEmpty()) {
            return DictionarySnapshot.missing();
        }

        SysDictTypeDO type = types.get(0);
        List<SysDictItemDO> items = dictItemMapper.selectList(
                new LambdaQueryWrapper<SysDictItemDO>()
                        .eq(SysDictItemDO::getDictTypeId, type.getId())
                        .orderByAsc(SysDictItemDO::getSortNo)
                        .orderByAsc(SysDictItemDO::getId)
        );

        List<DictionaryItem> enabledItems = new ArrayList<>();
        Map<String, String> displayNames = new LinkedHashMap<>();
        boolean typeEnabled = Integer.valueOf(1).equals(type.getStatus());
        if (items != null) {
            for (SysDictItemDO item : items) {
                if (item == null) {
                    continue;
                }
                displayNames.putIfAbsent(item.getItemValue(), item.getItemLabel());
                if (typeEnabled && Integer.valueOf(1).equals(item.getStatus())) {
                    enabledItems.add(toItem(item));
                }
            }
        }
        return new DictionarySnapshot(true, enabledItems, displayNames);
    }

    private DictionaryItem toItem(SysDictItemDO item) {
        return new DictionaryItem(
                item.getId() == null ? null : String.valueOf(item.getId()),
                item.getItemValue(),
                item.getItemLabel(),
                item.getSortNo()
        );
    }

    private void deleteSnapshotKey(String dictCode) {
        try {
            redisTemplate.delete(snapshotKey(dictCode));
        } catch (DataAccessException exception) {
            log.warn(
                    "字典缓存删除失败，等待 TTL 自然过期: dictCode={}, error={}",
                    dictCode,
                    exception.getClass().getSimpleName()
            );
        }
    }

    private void releaseLock(String lockKey, String token) {
        try {
            redisTemplate.execute(RELEASE_LOCK_SCRIPT, List.of(lockKey), token);
        } catch (DataAccessException exception) {
            log.warn(
                    "字典缓存加载锁释放失败，将由锁 TTL 过期: lockKey={}, error={}",
                    lockKey,
                    exception.getClass().getSimpleName()
            );
        }
    }

    static String normalizeDictCode(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String normalized = value.trim();
        return DICT_CODE_PATTERN.matcher(normalized).matches() ? normalized : null;
    }

    static Duration normalTtlForOffset(long offsetSeconds) {
        if (offsetSeconds < 0 || offsetSeconds > NORMAL_TTL_MAX_OFFSET_SECONDS) {
            throw new IllegalArgumentException("TTL offset must be between 0 and 60 seconds");
        }
        return Duration.ofSeconds(NORMAL_TTL_MIN_SECONDS + offsetSeconds);
    }

    Duration nextNormalTtl() {
        return normalTtlForOffset(
                ThreadLocalRandom.current().nextLong(NORMAL_TTL_MAX_OFFSET_SECONDS + 1)
        );
    }

    String snapshotKey(String normalizedCode) {
        return SNAPSHOT_KEY_PREFIX + normalizedCode;
    }

    String lockKey(String normalizedCode) {
        return LOAD_LOCK_KEY_PREFIX + normalizedCode;
    }

    private enum LookupState {
        HIT,
        MISS,
        UNAVAILABLE
    }

    private record LookupResult(LookupState state, DictionarySnapshot snapshot) {

        static LookupResult hit(DictionarySnapshot snapshot) {
            return new LookupResult(LookupState.HIT, snapshot);
        }

        static LookupResult miss() {
            return new LookupResult(LookupState.MISS, null);
        }

        static LookupResult unavailable() {
            return new LookupResult(LookupState.UNAVAILABLE, null);
        }
    }

    private record CachedSnapshot(
            @JsonProperty("schema_version") Integer schemaVersion,
            @JsonProperty("exists") Boolean exists,
            @JsonProperty("enabled_items") List<CachedItem> enabledItems,
            @JsonProperty("display_names") Map<String, String> displayNames
    ) {
    }

    private record CachedItem(
            @JsonProperty("id") String id,
            @JsonProperty("code") String code,
            @JsonProperty("name") String name,
            @JsonProperty("sort_no") Integer sortNo
    ) {
    }
}
