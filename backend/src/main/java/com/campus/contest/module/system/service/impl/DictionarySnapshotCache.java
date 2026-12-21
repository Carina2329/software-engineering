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
 * 字典快照的 Redis 缓存组件（Cache-Aside + 单飞回源 + 故障降级）。
 *
 * <p><b>业务定位：</b>字典是“读得极多、改得极少”的基础数据。本类把一次字典查询所需的
 * 启用项和历史显示名一起打包成 {@link DictionarySnapshot}，序列化为带版本号的 JSON 放入 Redis。
 * Redis 只负责加速，真正的数据源始终是 MySQL。</p>
 *
 * <p><b>一次读取的完整路线：</b></p>
 * <ol>
 *   <li><b>命中</b>：Redis 有合法 JSON → 直接返回快照；</li>
 *   <li><b>Redis 不可用</b>：连接/命令异常 → 不抛错，直接查 MySQL，保证字典接口仍可用；</li>
 *   <li><b>未命中</b>：用独立锁 Key 执行 {@code SET NX PX} 抢加载权。只有拿到随机 Token 的线程
 *       查 MySQL 并写缓存；其余线程每 50ms 重读缓存，最多等 2 秒，超时则自行查库兜底；</li>
 *   <li><b>获锁线程二次检查</b>：抢锁期间可能已有别的线程写好快照，因此拿到锁后再读一次，
 *       避免重复回源；最后在 {@code finally} 中用 Lua“先比较 Token 再删除”，只释放自己的锁。</li>
 * </ol>
 *
 * <p><b>缓存边界：</b></p>
 * <ul>
 *   <li>正常快照随机 TTL 270～330 秒（4.5～5.5 分钟），把不同 Key 的过期时间打散，降低雪崩风险；</li>
 *   <li>确认“字典类型不存在”的负缓存只放 30 秒，既挡穿透又不让小流量误判持续太久；</li>
 *   <li>“类型存在但没有启用项”属于正常快照，走正常 TTL，不能当成负缓存；</li>
 *   <li>坏 JSON、字段缺失、schema 版本不匹配一律视为无效并删除坏 Key，再回源 MySQL；</li>
 *   <li>当前没有字典写接口；直接改数据库后最长等待约 5.5 分钟自然过期，也可人工删对应 Key。
 *       未来写接口必须在 MySQL 提交成功后调用 {@link #evict(String)}。</li>
 * </ul>
 *
 * <p><b>调用关系：</b>{@code DictionaryQueryServiceImpl#getSnapshot} → 本类 →
 * {@code SysDictTypeMapper}/{@code SysDictItemMapper} + Redis。认证、会话、限流不经过本类，
 * 它们依赖 Redis 的安全语义，故障时必须失败关闭（503），不能套用这里的“失败查库”。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DictionarySnapshotCache {

    /** 快照 Key 前缀；完整 Key 为 cache:dict:snapshot:{dictCode}。 */
    static final String SNAPSHOT_KEY_PREFIX = "cache:dict:snapshot:";
    /** 单飞加载锁 Key 前缀；每个字典独立一把锁，避免不同字典互相阻塞。 */
    static final String LOAD_LOCK_KEY_PREFIX = "cache:dict:lock:";
    /** JSON 结构版本；以后字段含义变化时递增，旧缓存会被判为无效并自动重建。 */
    static final int SNAPSHOT_SCHEMA_VERSION = 1;
    /** “字典类型不存在”的负缓存时长（秒）；只用于缺失哨兵，不用于空字典。 */
    static final Duration NEGATIVE_TTL = Duration.ofSeconds(30);
    /** 加载锁的自动过期时间，防止持锁进程崩溃后锁永远不释放。 */
    static final Duration LOAD_LOCK_TTL = Duration.ofSeconds(15);
    /** 未获锁请求等待别人回源的最长时间，超过后宁可自己查库也不无限等待。 */
    static final Duration WAIT_TIMEOUT = Duration.ofSeconds(2);
    /** 等待期间重读 Redis 的间隔。 */
    static final Duration WAIT_INTERVAL = Duration.ofMillis(50);
    /** 正常快照最小 TTL：270 秒 = 4.5 分钟。 */
    static final long NORMAL_TTL_MIN_SECONDS = 270;
    /** 随机抖动上限 60 秒，实际 TTL 为 270 + [0,60] 秒。 */
    static final long NORMAL_TTL_MAX_OFFSET_SECONDS = 60;

    /** 只允许短字典编码，既做参数校验，也避免用户输入拼进 Redis Key 时出现空格或通配符。 */
    private static final Pattern DICT_CODE_PATTERN = Pattern.compile("[A-Za-z0-9_.:-]{1,32}");
    /**
     * 解锁必须原子执行“GET 比较 Token，相等才 DEL”。若先 GET 再 DEL，两步之间锁可能已过期
     * 并被另一个线程重新获得，此时直接 DEL 会误删别人的锁；Lua 在 Redis 内一次执行避免竞态。
     */
    private static final RedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """,
            Long.class
    );

    /** 读取字典类型是否存在。 */
    private final SysDictTypeMapper dictTypeMapper;
    /** 读取字典项；启用项与历史显示名都来自这张表。 */
    private final SysDictItemMapper dictItemMapper;
    /** Redis 字符串客户端，JSON 以 String 形式保存。 */
    private final StringRedisTemplate redisTemplate;
    /** 与项目统一配置一致的 Jackson 序列化器。 */
    private final ObjectMapper objectMapper;

    /**
     * 读取一个字典的只读快照，是缓存层唯一对外的查询入口。
     *
     * <p>先规范化编码；空值或不符合字符规则的值直接返回缺失哨兵，连 Redis 都不访问。
     * 命中直接返回；Redis 不可用则查库；只有真正“未命中”才进入单飞加载流程。</p>
     *
     * @param dictCode 字典编码，例如 CONTEST_CATEGORY
     * @return 命中的、刚回源的或缺失哨兵快照；本方法正常路径不因 Redis 故障抛异常
     */
    public DictionarySnapshot getSnapshot(String dictCode) {
        String normalizedCode = normalizeDictCode(dictCode);
        if (normalizedCode == null) {
            return DictionarySnapshot.missing();
        }

        // 第一跳：正常缓存读取，HIT 是热点路径，只访问一次 Redis。
        LookupResult cached = readSnapshot(normalizedCode);
        if (cached.state() == LookupState.HIT) {
            return cached.snapshot();
        }
        // Redis 命令失败：字典是可降级数据，直接回源 MySQL，本次不写缓存。
        if (cached.state() == LookupState.UNAVAILABLE) {
            return loadFromDatabase(normalizedCode);
        }
        // 只有真正的 MISS 才竞争加载锁，避免 Redis 故障时还去做无效加锁。
        return loadWithSingleFlight(normalizedCode);
    }

    /**
     * 主动删除指定字典快照（只删快照 Key，不碰加载锁）。
     *
     * <p><b>调用时机：</b>未来的字典修改接口必须在 MySQL 事务提交成功后调用。不能先删缓存再提交事务，
     * 否则并发读可能在提交前把旧数据重新写回缓存。本方法吞掉 Redis 删除异常并记录告警，
     * 删除失败时只能等 TTL 自然过期。</p>
     */
    public void evict(String dictCode) {
        String normalizedCode = normalizeDictCode(dictCode);
        if (normalizedCode == null) {
            return;
        }
        deleteSnapshotKey(normalizedCode);
    }

    /**
     * 单飞加载（single-flight）：同一个字典同一时刻尽量只让一个线程查 MySQL。
     *
     * <p>每个请求生成独立随机 Token 作为锁的值。{@code setIfAbsent} 成功后：
     * 先二次读快照（可能在等锁期间已被别人填好）→ 仍需回源才查库并写缓存 →
     * 无论成功或异常都在 {@code finally} 释放锁。没抢到锁的请求不空转数据库，
     * 而是进入 {@link #waitForSnapshot(String)} 短轮询，超时再由自己查库。</p>
     *
     * <p>边界：锁只降低并发回源概率，不是业务互斥锁；即使锁过期导致两个线程都查库，
     * 最终写入的也是同一份数据库事实，结果仍正确。</p>
     */
    private DictionarySnapshot loadWithSingleFlight(String dictCode) {
        String lockKey = lockKey(dictCode);
        String token = UUID.randomUUID().toString();
        Boolean locked;
        try {
            // SET lockKey token NX PX 15000：原子“不存在才设置”，并带过期时间防死锁。
            locked = redisTemplate.opsForValue().setIfAbsent(lockKey, token, LOAD_LOCK_TTL);
        } catch (DataAccessException exception) {
            // Redis 在获取锁时故障：不能再依赖缓存协调，直接降级查 MySQL。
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
            // 锁已被其他线程持有；本线程只等待结果，不反复回源给数据库加压。
            return waitForSnapshot(dictCode);
        }

        try {
            // 双重检查：抢锁的短暂间隙里，前一个持锁者可能已经写好快照。
            LookupResult recheck = readSnapshot(dictCode);
            if (recheck.state() == LookupState.HIT) {
                return recheck.snapshot();
            }
            if (recheck.state() == LookupState.UNAVAILABLE) {
                return loadFromDatabase(dictCode);
            }

            // 真正回源。writeSnapshot 自己吞掉缓存写失败，因此数据库结果仍能正常返回。
            DictionarySnapshot loaded = loadFromDatabase(dictCode);
            writeSnapshot(dictCode, loaded);
            return loaded;
        } finally {
            // 只释放自己 Token 对应的锁；即使前面 return 或抛运行时异常也会执行。
            releaseLock(lockKey, token);
        }
    }

    /**
     * 未抢到加载锁时的等待策略：每 50ms 重读快照，最长等 2 秒。
     *
     * <p>等到 HIT 立即返回；Redis 中途不可用或等待超时则自己查库兜底。
     * 线程被中断时保留中断标记（交回上层线程调度）并停止等待，同样查库保证接口响应。</p>
     */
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

            // 用单调时钟算剩余预算；最后一轮睡眠不超过剩余时间，也不小于 1ms。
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
                // 恢复中断位，避免吞掉中断信号；随后直接查库完成本次请求。
                Thread.currentThread().interrupt();
                return loadFromDatabase(dictCode);
            }
        }
    }

    /**
     * 读取并校验缓存，返回三态结果：HIT / MISS / UNAVAILABLE。
     *
     * <p>Redis 没这个 Key 是 MISS；连接或命令异常是 UNAVAILABLE；取到字符串却解码失败，
     * 说明 Key 内容损坏或版本过旧，先删坏 Key 再按 MISS 回源，让下一次读取拿到新快照。</p>
     */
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

        // JSON 能读出字符串不代表结构可信：版本、必填字段和业务不变量都要逐项检查。
        Optional<DictionarySnapshot> decoded = decodeSnapshot(payload);
        if (decoded.isEmpty()) {
            log.warn("字典缓存内容无效，删除后回源数据库: dictCode={}", dictCode);
            deleteSnapshotKey(dictCode);
            return LookupResult.miss();
        }
        return LookupResult.hit(decoded.get());
    }

    /**
     * 把缓存中的 JSON 还原为领域快照，是防“脏缓存/旧格式”拖垮业务的安全阀。
     *
     * <p>以下任一情况返回 empty：JSON 语法错误；schema_version 不是当前版本；exists、列表或
     * 名称表缺失；声明“字典不存在”却夹带启用项或名称；启用项任一字段缺失；名称表有 null 键/值。
     * 只有全部通过才构造不可变快照。</p>
     */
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
                // 缺失哨兵必须完全为空，否则自相矛盾，不能直接相信。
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
                    // Map 中出现 null 会在下游查找/遍历时留下隐患，整份快照判为损坏。
                    return Optional.empty();
                }
                displayNames.put(entry.getKey(), entry.getValue());
            }
            return Optional.of(new DictionarySnapshot(cached.exists(), enabledItems, displayNames));
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    /**
     * 将数据库快照序列化并写回 Redis，同时决定 TTL。
     *
     * <p>类型存在 → 随机 270～330 秒；类型不存在 → 固定 30 秒负缓存。
     * 缓存只是加速手段，因此序列化或 Redis 写入失败只记告警，不能影响本次已经查到的数据库结果。
     * 缓存 JSON 使用稳定蛇形字段名，隔离 Java record 命名变化。</p>
     */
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

    /**
     * 唯一真正查询 MySQL 的方法，负责拼出完整快照。
     *
     * <p><b>查询顺序：</b>先按 dict_code 查类型，再按 type_id 查全部字典项，按 sort_no、id 排序。
     * <b>为什么保留停用项：</b>每个字典项的 value→label 都放进 displayNames，历史数据才能翻译；
     * <b>为什么启用列表要双重判断：</b>只有“字典类型启用且字典项启用”才进入 enabledItems，
     * 整个字典类型被停用时，下拉列表为空，但历史名称仍然可读。</p>
     *
     * <p>查不到类型返回 {@link DictionarySnapshot#missing()}；查得到类型则 exists=true，
     * 即使一个字典项都没有也是合法空字典。</p>
     */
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
                // 名称映射不按启用状态过滤：停用只影响“还能不能选”，不影响“以前选过怎么显示”。
                displayNames.putIfAbsent(item.getItemValue(), item.getItemLabel());
                // 只有类型启用且子项 status=1 才是当前合法可选项。
                if (typeEnabled && Integer.valueOf(1).equals(item.getStatus())) {
                    enabledItems.add(toItem(item));
                }
            }
        }
        return new DictionarySnapshot(true, enabledItems, displayNames);
    }

    /** 把数据库实体转成缓存友好的精简结构，只保留前端展示和校验真正需要的字段。 */
    private DictionaryItem toItem(SysDictItemDO item) {
        return new DictionaryItem(
                item.getId() == null ? null : String.valueOf(item.getId()),
                item.getItemValue(),
                item.getItemLabel(),
                item.getSortNo()
        );
    }

    /**
     * 删除快照 Key。坏数据清理、主动失效都走这里；删除失败只告警并依赖 TTL 自愈，
     * 不会让一次后台清理失败演变成业务接口 500。
     */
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

    /**
     * 执行 Lua 脚本释放加载锁。比较的是本线程写入的随机 Token，
     * 因此锁即使因超时被别的线程重新获取，也不会误删。
     * 释放失败通常意味着 Redis 不可用，此时锁会靠 15 秒 TTL 自动消失，记告警即可。
     */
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

    /**
     * 规范化并白名单校验字典编码：去首尾空白，长度 1～32，只允许字母数字和 {@code _ . : -}。
     * 不合法或空白返回 null，调用方把它当作“字典不存在”。严格白名单也能防止异常 Key 注入。
     */
    static String normalizeDictCode(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String normalized = value.trim();
        return DICT_CODE_PATTERN.matcher(normalized).matches() ? normalized : null;
    }

    /** 把随机偏移秒数换成 TTL；测试和调用点使用严格边界 [0,60]，越界抛参数异常。 */
    static Duration normalTtlForOffset(long offsetSeconds) {
        if (offsetSeconds < 0 || offsetSeconds > NORMAL_TTL_MAX_OFFSET_SECONDS) {
            throw new IllegalArgumentException("TTL offset must be between 0 and 60 seconds");
        }
        return Duration.ofSeconds(NORMAL_TTL_MIN_SECONDS + offsetSeconds);
    }

    /** 为每个正常快照独立抽签 0～60 秒抖动，避免一批 Key 在同一秒集体失效（雪崩）。 */
    Duration nextNormalTtl() {
        return normalTtlForOffset(
                ThreadLocalRandom.current().nextLong(NORMAL_TTL_MAX_OFFSET_SECONDS + 1)
        );
    }

    /** 构造快照 Key；入参必须已经过 {@link #normalizeDictCode(String)} 校验。 */
    String snapshotKey(String normalizedCode) {
        return SNAPSHOT_KEY_PREFIX + normalizedCode;
    }

    /** 构造加载锁 Key；与快照 Key 分开，解锁或过期不会误删已写好的快照。 */
    String lockKey(String normalizedCode) {
        return LOAD_LOCK_KEY_PREFIX + normalizedCode;
    }

    /** 缓存读取的三种结果：命中、未命中、Redis 不可用。 */
    private enum LookupState {
        HIT,
        MISS,
        UNAVAILABLE
    }

    /** 把“状态 + 可选快照”作为一个小值对象返回，避免用 null 同时表达多种含义。 */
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

    /**
     * Redis 中保存的 JSON 结构。与领域快照分开是为了显式带 schema_version，
     * 并防止数据库/领域对象新增字段时无意改变缓存协议。
     */
    private record CachedSnapshot(
            @JsonProperty("schema_version") Integer schemaVersion,
            @JsonProperty("exists") Boolean exists,
            @JsonProperty("enabled_items") List<CachedItem> enabledItems,
            @JsonProperty("display_names") Map<String, String> displayNames
    ) {
    }

    /** 缓存中的启用项结构，字段固定且全部可空，在反序列化后由 decodeSnapshot 严格验空。 */
    private record CachedItem(
            @JsonProperty("id") String id,
            @JsonProperty("code") String code,
            @JsonProperty("name") String name,
            @JsonProperty("sort_no") Integer sortNo
    ) {
    }
}
