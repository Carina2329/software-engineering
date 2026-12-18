package com.campus.contest.module.system.service.impl;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.system.entity.SysDictItemDO;
import com.campus.contest.module.system.entity.SysDictTypeDO;
import com.campus.contest.module.system.mapper.SysDictItemMapper;
import com.campus.contest.module.system.mapper.SysDictTypeMapper;
import com.campus.contest.security.AuthSessionService;
import com.campus.contest.security.SessionTokenCodec;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "RUN_REDIS_TESTS", matches = "true")
class DictionarySnapshotCacheRedisTest {

    private static final int THREADS = 20;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void twentyConcurrentRequestsTriggerSingleDatabaseLoadAndWriteValidSnapshot() throws Exception {
        LettuceConnectionFactory factory = connectionFactory(6379);
        StringRedisTemplate redis = new StringRedisTemplate(factory);
        String code = randomCode("D");
        SysDictTypeMapper typeMapper = mock(SysDictTypeMapper.class);
        SysDictItemMapper itemMapper = mock(SysDictItemMapper.class);
        AtomicInteger typeLoads = new AtomicInteger();
        AtomicInteger itemLoads = new AtomicInteger();
        when(typeMapper.selectList(any())).thenAnswer(invocation -> {
            typeLoads.incrementAndGet();
            sleep(120);
            return List.of(type(9L, code, 1));
        });
        when(itemMapper.selectList(any())).thenAnswer(invocation -> {
            itemLoads.incrementAndGet();
            sleep(120);
            return List.of(
                    item(101L, "510000", "四川省", 1, 1),
                    item(102L, "540000", "历史旧省", 2, 0)
            );
        });
        DictionarySnapshotCache cache = new DictionarySnapshotCache(
                typeMapper,
                itemMapper,
                redis,
                objectMapper
        );
        String snapshotKey = cache.snapshotKey(code);
        String lockKey = cache.lockKey(code);
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);

        try {
            CountDownLatch ready = new CountDownLatch(THREADS);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<DictionarySnapshot>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    await(start);
                    return cache.getSnapshot(" " + code + " ");
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<DictionarySnapshot> future : futures) {
                DictionarySnapshot snapshot = future.get(10, TimeUnit.SECONDS);
                assertThat(snapshot.exists()).isTrue();
                assertThat(snapshot.enabledItems())
                        .extracting(item -> item.name())
                        .containsExactly("四川省");
                assertThat(snapshot.displayNames()).containsEntry("540000", "历史旧省");
            }

            assertThat(typeLoads).hasValue(1);
            assertThat(itemLoads).hasValue(1);
            assertThat(redis.hasKey(lockKey)).isFalse();
            Long ttlMillis = redis.getExpire(snapshotKey, TimeUnit.MILLISECONDS);
            assertThat(ttlMillis)
                    .isNotNull()
                    .isBetween(240_000L, 330_000L);
            String payload = redis.opsForValue().get(snapshotKey);
            assertThat(payload).isNotBlank();
            JsonNode json = objectMapper.readTree(payload);
            assertThat(json.path("schema_version").asInt()).isEqualTo(1);
            assertThat(json.path("exists").asBoolean()).isTrue();
            assertThat(json.path("enabled_items").size()).isEqualTo(1);
            assertThat(json.path("display_names").path("540000").asText()).isEqualTo("历史旧省");

            System.out.printf(
                    "DICTIONARY_CACHE_REAL key=%s ttlMillis=%d concurrentRequests=%d "
                            + "snapshotLoads=%d typeQueries=%d itemQueries=%d%n",
                    snapshotKey,
                    ttlMillis,
                    THREADS,
                    typeLoads.get(),
                    typeLoads.get(),
                    itemLoads.get()
            );
        } finally {
            executor.shutdownNow();
            redis.delete(List.of(snapshotKey, lockKey));
            factory.destroy();
        }
    }

    @Test
    void corruptJsonIsOverwrittenAndEvictReloadsNewDatabaseValue() throws Exception {
        LettuceConnectionFactory factory = connectionFactory(6379);
        StringRedisTemplate redis = new StringRedisTemplate(factory);
        String code = randomCode("C");
        SysDictTypeMapper typeMapper = mock(SysDictTypeMapper.class);
        SysDictItemMapper itemMapper = mock(SysDictItemMapper.class);
        AtomicReference<List<SysDictItemDO>> items = new AtomicReference<>(List.of(
                item(101L, "AI", "人工智能旧名", 1, 1),
                item(102L, "LEGACY", "历史停用分类", 2, 0)
        ));
        AtomicInteger itemLoads = new AtomicInteger();
        when(typeMapper.selectList(any())).thenReturn(List.of(type(9L, code, 1)));
        when(itemMapper.selectList(any())).thenAnswer(invocation -> {
            itemLoads.incrementAndGet();
            return items.get();
        });
        DictionarySnapshotCache cache = new DictionarySnapshotCache(
                typeMapper,
                itemMapper,
                redis,
                objectMapper
        );
        DictionaryQueryServiceImpl service = new DictionaryQueryServiceImpl(cache);
        String snapshotKey = cache.snapshotKey(code);
        String lockKey = cache.lockKey(code);

        try {
            DictionarySnapshot first = cache.getSnapshot(code);
            assertThat(first.enabledItems())
                    .extracting(item -> item.name())
                    .containsExactly("人工智能旧名");
            assertThat(service.findEnabledName(code, "LEGACY")).isEmpty();
            assertThat(service.findDisplayName(code, "LEGACY"))
                    .contains("历史停用分类");
            assertThat(redis.hasKey(snapshotKey)).isTrue();

            redis.opsForValue().set(snapshotKey, "{broken", Duration.ofMinutes(1));
            items.set(List.of(
                    item(101L, "AI", "人工智能新名", 1, 1),
                    item(102L, "LEGACY", "历史停用分类", 2, 0)
            ));
            DictionarySnapshot recovered = cache.getSnapshot(code);
            assertThat(recovered.enabledItems())
                    .extracting(item -> item.name())
                    .containsExactly("人工智能新名");
            String recoveredPayload = redis.opsForValue().get(snapshotKey);
            assertThat(recoveredPayload).isNotEqualTo("{broken");
            assertThat(objectMapper.readTree(recoveredPayload).path("schema_version").asInt())
                    .isEqualTo(1);

            items.set(List.of(
                    item(101L, "AI", "人工智能最终名", 1, 1),
                    item(102L, "LEGACY", "历史停用分类", 2, 0)
            ));
            cache.evict(code);
            assertThat(redis.hasKey(snapshotKey)).isFalse();
            DictionarySnapshot afterEvict = cache.getSnapshot(code);
            assertThat(afterEvict.enabledItems())
                    .extracting(item -> item.name())
                    .containsExactly("人工智能最终名");
            assertThat(itemLoads).hasValue(3);

            System.out.printf(
                    "DICTIONARY_CACHE_RECOVERY key=%s corruptJson=overwritten "
                            + "historicalName=ok evictReload=ok loads=%d%n",
                    snapshotKey,
                    itemLoads.get()
            );
        } finally {
            redis.delete(List.of(snapshotKey, lockKey));
            factory.destroy();
        }
    }

    @Test
    void missingDictionaryUsesShortNegativeTtl() throws Exception {
        LettuceConnectionFactory factory = connectionFactory(6379);
        StringRedisTemplate redis = new StringRedisTemplate(factory);
        String code = randomCode("Z");
        SysDictTypeMapper typeMapper = mock(SysDictTypeMapper.class);
        SysDictItemMapper itemMapper = mock(SysDictItemMapper.class);
        when(typeMapper.selectList(any())).thenReturn(List.of());
        DictionarySnapshotCache cache = new DictionarySnapshotCache(
                typeMapper,
                itemMapper,
                redis,
                objectMapper
        );
        String snapshotKey = cache.snapshotKey(code);
        String lockKey = cache.lockKey(code);

        try {
            DictionarySnapshot snapshot = cache.getSnapshot(code);
            assertThat(snapshot).isEqualTo(DictionarySnapshot.missing());
            Long ttlMillis = redis.getExpire(snapshotKey, TimeUnit.MILLISECONDS);
            assertThat(ttlMillis)
                    .isNotNull()
                    .isBetween(15_000L, 30_000L);
            JsonNode json = objectMapper.readTree(redis.opsForValue().get(snapshotKey));
            assertThat(json.path("exists").asBoolean()).isFalse();
            assertThat(json.path("enabled_items").size()).isZero();
            assertThat(json.path("display_names").size()).isZero();

            System.out.printf(
                    "DICTIONARY_CACHE_NEGATIVE key=%s ttlMillis=%d exists=false%n",
                    snapshotKey,
                    ttlMillis
            );
        } finally {
            redis.delete(List.of(snapshotKey, lockKey));
            factory.destroy();
        }
    }

    @Test
    void redisFailureFallsBackToDatabaseWhileAuthStillFailsClosed() {
        LettuceConnectionFactory factory = connectionFactory(6390);
        StringRedisTemplate unavailableRedis = new StringRedisTemplate(factory);
        SysDictTypeMapper typeMapper = mock(SysDictTypeMapper.class);
        SysDictItemMapper itemMapper = mock(SysDictItemMapper.class);
        when(typeMapper.selectList(any())).thenReturn(List.of(type(9L, "CN_PROVINCE", 1)));
        when(itemMapper.selectList(any())).thenReturn(List.of(
                item(101L, "510000", "四川省", 1, 1)
        ));
        DictionarySnapshotCache cache = new DictionarySnapshotCache(
                typeMapper,
                itemMapper,
                unavailableRedis,
                objectMapper
        );
        DictionaryQueryServiceImpl dictionaryService = new DictionaryQueryServiceImpl(cache);

        try {
            assertThat(dictionaryService.listEnabledItems("CN_PROVINCE"))
                    .extracting(item -> item.name())
                    .containsExactly("四川省");
            assertThat(dictionaryService.containsEnabledValue("CN_PROVINCE", "510000")).isTrue();
            assertThat(dictionaryService.findDisplayName("CN_PROVINCE", "510000"))
                    .contains("四川省");

            SessionTokenCodec codec = new SessionTokenCodec();
            AuthSessionService authService = new AuthSessionService(
                    unavailableRedis,
                    objectMapper,
                    codec
            );
            String sessionId = codec.newSessionId();
            assertThatThrownBy(() -> authService.create(
                    1L,
                    "redis_user",
                    "Redis User",
                    null,
                    Set.of("STUDENT"),
                    Set.of(),
                    Set.of("SELF"),
                    codec.newRefreshToken(sessionId),
                    Duration.ofMinutes(1)
            )).isInstanceOfSatisfying(BizException.class, error ->
                    assertThat(error.getCode())
                            .isEqualTo(ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode())
            );

            System.out.println(
                    "DICTIONARY_CACHE_REDIS_DOWN dictionaryFallback=ok authCode=50003"
            );
        } finally {
            factory.destroy();
        }
    }

    private LettuceConnectionFactory connectionFactory(int port) {
        LettuceConnectionFactory factory = new LettuceConnectionFactory("127.0.0.1", port);
        String password = System.getenv("REDIS_PASSWORD");
        if (password != null && !password.isBlank()) {
            factory.setPassword(password);
        }
        factory.afterPropertiesSet();
        return factory;
    }

    private String randomCode(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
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

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
