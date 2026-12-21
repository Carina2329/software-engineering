package com.campus.contest.module.system.service.impl;

import com.campus.contest.module.system.entity.SysDictItemDO;
import com.campus.contest.module.system.entity.SysDictTypeDO;
import com.campus.contest.module.system.mapper.SysDictItemMapper;
import com.campus.contest.module.system.mapper.SysDictTypeMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DictionarySnapshotCacheTest {

    private static final String SNAPSHOT_KEY = "cache:dict:snapshot:CN_PROVINCE";
    private static final String LOCK_KEY = "cache:dict:lock:CN_PROVINCE";

    @Mock
    private SysDictTypeMapper dictTypeMapper;
    @Mock
    private SysDictItemMapper dictItemMapper;
    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private DictionarySnapshotCache cache;

    @BeforeEach
    void setUp() {
        cache = new DictionarySnapshotCache(
                dictTypeMapper,
                dictItemMapper,
                redisTemplate,
                objectMapper
        );
    }

    @Test
    @DisplayName("未命中时查询一次数据库并写入完整快照，停用历史项仍保留名称")
    void loadsFullSnapshotAndWritesJsonWithNormalTtl() throws Exception {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(SNAPSHOT_KEY)).thenReturn(null);
        when(valueOperations.setIfAbsent(eq(LOCK_KEY), anyString(), eq(DictionarySnapshotCache.LOAD_LOCK_TTL)))
                .thenReturn(true);
        when(dictTypeMapper.selectList(any())).thenReturn(List.of(type(9L, "CN_PROVINCE", 1)));
        when(dictItemMapper.selectList(any())).thenReturn(List.of(
                item(101L, "510000", "四川省", 1, 1),
                item(102L, "540000", "历史旧省", 2, 0)
        ));
        stubLockRelease();

        DictionarySnapshot snapshot = cache.getSnapshot(" CN_PROVINCE ");

        assertThat(snapshot.exists()).isTrue();
        assertThat(snapshot.enabledItems())
                .extracting(item -> item.code())
                .containsExactly("510000");
        assertThat(snapshot.displayNames())
                .containsEntry("510000", "四川省")
                .containsEntry("540000", "历史旧省");

        ArgumentCaptor<String> tokenCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOperations).setIfAbsent(
                eq(LOCK_KEY),
                tokenCaptor.capture(),
                eq(DictionarySnapshotCache.LOAD_LOCK_TTL)
        );
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Duration> ttlCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).set(eq(SNAPSHOT_KEY), jsonCaptor.capture(), ttlCaptor.capture());
        assertThat(ttlCaptor.getValue())
                .isBetween(Duration.ofSeconds(270), Duration.ofSeconds(330));

        JsonNode payload = objectMapper.readTree(jsonCaptor.getValue());
        assertThat(payload.path("schema_version").asInt())
                .isEqualTo(DictionarySnapshotCache.SNAPSHOT_SCHEMA_VERSION);
        assertThat(payload.path("exists").asBoolean()).isTrue();
        assertThat(payload.path("enabled_items").size()).isEqualTo(1);
        assertThat(payload.path("display_names").path("540000").asText()).isEqualTo("历史旧省");
        verify(redisTemplate).execute(
                any(RedisScript.class),
                eq(List.of(LOCK_KEY)),
                eq(tokenCaptor.getValue())
        );
    }

    @Test
    @DisplayName("缓存命中时直接返回快照且不查询数据库")
    void returnsValidCachedSnapshotWithoutDbQuery() throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
                "schema_version", DictionarySnapshotCache.SNAPSHOT_SCHEMA_VERSION,
                "exists", true,
                "enabled_items", List.of(Map.of(
                        "id", "101",
                        "code", "510000",
                        "name", "四川省",
                        "sort_no", 1
                )),
                "display_names", Map.of(
                        "510000", "四川省",
                        "540000", "历史旧省"
                )
        ));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(SNAPSHOT_KEY)).thenReturn(payload);

        DictionarySnapshot snapshot = cache.getSnapshot("CN_PROVINCE");

        assertThat(snapshot.enabledItems())
                .extracting(item -> item.name())
                .containsExactly("四川省");
        assertThat(snapshot.displayNames()).containsEntry("540000", "历史旧省");
        verifyNoInteractions(dictTypeMapper, dictItemMapper);
        verify(valueOperations, never()).setIfAbsent(anyString(), anyString(), any(Duration.class));
        verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("字典不存在时写入约三十秒的空值哨兵并保持空返回")
    void writesNegativeSentinelWithShortTtl() throws Exception {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("cache:dict:snapshot:UNKNOWN")).thenReturn(null);
        when(valueOperations.setIfAbsent(
                eq("cache:dict:lock:UNKNOWN"),
                anyString(),
                eq(DictionarySnapshotCache.LOAD_LOCK_TTL)
        )).thenReturn(true);
        when(dictTypeMapper.selectList(any())).thenReturn(List.of());
        stubLockRelease();

        DictionarySnapshot snapshot = cache.getSnapshot("UNKNOWN");

        assertThat(snapshot).isEqualTo(DictionarySnapshot.missing());
        verify(dictItemMapper, never()).selectList(any());
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Duration> ttlCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).set(
                eq("cache:dict:snapshot:UNKNOWN"),
                jsonCaptor.capture(),
                ttlCaptor.capture()
        );
        assertThat(ttlCaptor.getValue()).isEqualTo(DictionarySnapshotCache.NEGATIVE_TTL);
        JsonNode payload = objectMapper.readTree(jsonCaptor.getValue());
        assertThat(payload.path("exists").asBoolean()).isFalse();
        assertThat(payload.path("enabled_items").size()).isZero();
        assertThat(payload.path("display_names").size()).isZero();
    }

    @Test
    @DisplayName("字典类型停用时保留历史名称但不返回启用项")
    void disabledDictionaryStillKeepsHistoricalDisplayNames() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(SNAPSHOT_KEY)).thenReturn(null);
        when(valueOperations.setIfAbsent(eq(LOCK_KEY), anyString(), eq(DictionarySnapshotCache.LOAD_LOCK_TTL)))
                .thenReturn(true);
        when(dictTypeMapper.selectList(any())).thenReturn(List.of(type(9L, "CN_PROVINCE", 0)));
        when(dictItemMapper.selectList(any())).thenReturn(List.of(
                item(101L, "510000", "四川省", 1, 1),
                item(102L, "540000", "历史旧省", 2, 0)
        ));
        stubLockRelease();

        DictionarySnapshot snapshot = cache.getSnapshot("CN_PROVINCE");

        assertThat(snapshot.exists()).isTrue();
        assertThat(snapshot.enabledItems()).isEmpty();
        assertThat(snapshot.displayNames())
                .containsEntry("510000", "四川省")
                .containsEntry("540000", "历史旧省");
    }

    @Test
    @DisplayName("JSON 损坏时删除坏 Key、回源数据库并重新写入")
    void deletesCorruptJsonAndReloads() throws Exception {
        assertInvalidCachedPayloadReloaded("{broken-json");
    }

    @Test
    @DisplayName("JSON 字段缺失时删除坏 Key、回源数据库并重新写入")
    void deletesMissingFieldJsonAndReloads() throws Exception {
        assertInvalidCachedPayloadReloaded(
                "{\"schema_version\":1,\"exists\":true,\"enabled_items\":[]}"
        );
    }

    @Test
    @DisplayName("快照版本不匹配时删除坏 Key、回源数据库并重新写入")
    void deletesVersionMismatchJsonAndReloads() throws Exception {
        assertInvalidCachedPayloadReloaded(
                "{\"schema_version\":99,\"exists\":true,\"enabled_items\":[],\"display_names\":{}}"
        );
    }

    @Test
    @DisplayName("Redis 读取失败时直接回源数据库且不抛异常")
    void redisReadFailureFallsBackToDatabase() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(SNAPSHOT_KEY))
                .thenThrow(new RedisConnectionFailureException("redis down"));
        when(dictTypeMapper.selectList(any())).thenReturn(List.of(type(9L, "CN_PROVINCE", 1)));
        when(dictItemMapper.selectList(any())).thenReturn(List.of(
                item(101L, "510000", "四川省", 1, 1)
        ));

        DictionarySnapshot snapshot = cache.getSnapshot("CN_PROVINCE");

        assertThat(snapshot.enabledItems())
                .extracting(item -> item.name())
                .containsExactly("四川省");
        verify(valueOperations, never()).setIfAbsent(anyString(), anyString(), any(Duration.class));
        verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("未获锁请求有限等待后回源数据库，不会无限阻塞")
    void lockWaiterFallsBackToDatabaseAfterBoundedWait() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(SNAPSHOT_KEY)).thenReturn(null);
        when(valueOperations.setIfAbsent(eq(LOCK_KEY), anyString(), eq(DictionarySnapshotCache.LOAD_LOCK_TTL)))
                .thenReturn(false);
        when(dictTypeMapper.selectList(any())).thenReturn(List.of(type(9L, "CN_PROVINCE", 1)));
        when(dictItemMapper.selectList(any())).thenReturn(List.of(
                item(101L, "510000", "四川省", 1, 1)
        ));
        long startedAt = System.nanoTime();

        DictionarySnapshot snapshot = cache.getSnapshot("CN_PROVINCE");

        Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);
        assertThat(snapshot.enabledItems())
                .extracting(item -> item.name())
                .containsExactly("四川省");
        assertThat(elapsed)
                .isGreaterThanOrEqualTo(DictionarySnapshotCache.WAIT_TIMEOUT.minusMillis(100))
                .isLessThan(Duration.ofSeconds(4));
        verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
        verify(redisTemplate, never()).execute(
                any(RedisScript.class),
                anyList(),
                any(Object[].class)
        );
    }

    @Test
    @DisplayName("Redis 写入失败时仍返回本次数据库结果")
    void redisWriteFailureStillReturnsDatabaseSnapshot() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(SNAPSHOT_KEY)).thenReturn(null);
        when(valueOperations.setIfAbsent(eq(LOCK_KEY), anyString(), eq(DictionarySnapshotCache.LOAD_LOCK_TTL)))
                .thenReturn(true);
        when(dictTypeMapper.selectList(any())).thenReturn(List.of(type(9L, "CN_PROVINCE", 1)));
        when(dictItemMapper.selectList(any())).thenReturn(List.of(
                item(101L, "510000", "四川省", 1, 1)
        ));
        doThrow(new RedisConnectionFailureException("redis down"))
                .when(valueOperations)
                .set(eq(SNAPSHOT_KEY), anyString(), any(Duration.class));
        stubLockRelease();

        DictionarySnapshot snapshot = cache.getSnapshot("CN_PROVINCE");

        assertThat(snapshot.enabledItems())
                .extracting(item -> item.name())
                .containsExactly("四川省");
    }

    @Test
    @DisplayName("evict 删除指定字典快照，Redis 删除失败不抛出")
    void evictDeletesSnapshotKeyAndSwallowsRedisFailure() {
        cache.evict(" CN_PROVINCE ");
        verify(redisTemplate).delete(SNAPSHOT_KEY);

        doThrow(new RedisConnectionFailureException("redis down"))
                .when(redisTemplate)
                .delete(SNAPSHOT_KEY);
        assertThatCode(() -> cache.evict("CN_PROVINCE")).doesNotThrowAnyException();
        verifyNoInteractions(dictTypeMapper, dictItemMapper);
    }

    @Test
    @DisplayName("非法字典编码不进入 Redis 或数据库")
    void rejectsInvalidDictionaryCodeBeforeCacheAccess() {
        assertThat(cache.getSnapshot(" ")).isEqualTo(DictionarySnapshot.missing());
        assertThat(cache.getSnapshot("BAD CODE")).isEqualTo(DictionarySnapshot.missing());
        assertThat(cache.getSnapshot("A".repeat(33))).isEqualTo(DictionarySnapshot.missing());

        verifyNoInteractions(redisTemplate, dictTypeMapper, dictItemMapper);
    }

    @Test
    @DisplayName("随机 TTL 边界落在四分半到五分半之间")
    void normalTtlStaysWithinExpectedRange() {
        assertThat(DictionarySnapshotCache.normalTtlForOffset(0))
                .isEqualTo(Duration.ofSeconds(270));
        assertThat(DictionarySnapshotCache.normalTtlForOffset(60))
                .isEqualTo(Duration.ofSeconds(330));
        for (int i = 0; i < 500; i++) {
            assertThat(cache.nextNormalTtl())
                    .isBetween(Duration.ofSeconds(270), Duration.ofSeconds(330));
        }
    }

    private void assertInvalidCachedPayloadReloaded(String invalidPayload) throws Exception {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(SNAPSHOT_KEY))
                .thenReturn(invalidPayload)
                .thenReturn(null);
        when(valueOperations.setIfAbsent(eq(LOCK_KEY), anyString(), eq(DictionarySnapshotCache.LOAD_LOCK_TTL)))
                .thenReturn(true);
        when(dictTypeMapper.selectList(any())).thenReturn(List.of(type(9L, "CN_PROVINCE", 1)));
        when(dictItemMapper.selectList(any())).thenReturn(List.of(
                item(101L, "510000", "四川省", 1, 1)
        ));
        stubLockRelease();

        DictionarySnapshot snapshot = cache.getSnapshot("CN_PROVINCE");

        assertThat(snapshot.enabledItems())
                .extracting(item -> item.name())
                .containsExactly("四川省");
        verify(redisTemplate).delete(SNAPSHOT_KEY);
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOperations).set(eq(SNAPSHOT_KEY), jsonCaptor.capture(), any(Duration.class));
        JsonNode rewritten = objectMapper.readTree(jsonCaptor.getValue());
        assertThat(rewritten.path("schema_version").asInt())
                .isEqualTo(DictionarySnapshotCache.SNAPSHOT_SCHEMA_VERSION);
    }

    @SuppressWarnings("unchecked")
    private void stubLockRelease() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(1L);
    }

    private SysDictTypeDO type(Long id, String code, int status) {
        SysDictTypeDO type = new SysDictTypeDO();
        type.setId(id);
        type.setDictCode(code);
        type.setStatus(status);
        type.setDeleted(0);
        return type;
    }

    private SysDictItemDO item(
            Long id,
            String value,
            String label,
            int sortNo,
            int status
    ) {
        SysDictItemDO item = new SysDictItemDO();
        item.setId(id);
        item.setItemValue(value);
        item.setItemLabel(label);
        item.setSortNo(sortNo);
        item.setStatus(status);
        item.setDeleted(0);
        return item;
    }
}
