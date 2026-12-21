package com.campus.contest.module.system.service.impl;

import com.campus.contest.module.system.service.DictionaryQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 字典查询服务：业务代码读取字典时统一经过这里，不直接拼 SQL 或直接访问 Redis。
 *
 * <p><b>它解决什么问题：</b>学校类型、竞赛分类等“下拉选项”读得多、改得少。
 * 如果每次校验或回显都查 MySQL，热点接口会被大量重复查询拖慢；因此把一次字典查询
 * 委托给 {@link DictionarySnapshotCache}，由缓存层负责 Redis、互斥回源和降级。</p>
 *
 * <p><b>两种查询口径：</b></p>
 * <ul>
 *   <li>{@code *Enabled*}：只认“启用中”的选项，适合新增报名、校验用户提交的值是否合法；</li>
 *   <li>{@code *DisplayName*}：同时包含已停用项，只用于把历史数据里的编码翻译成中文名。
 *       否则管理员停用某个旧选项后，历史申请会突然只显示一串编码。</li>
 * </ul>
 *
 * <p><b>调用关系：</b>各业务 Service → 本类 → {@code DictionarySnapshotCache#getSnapshot}；
 * 本类只做参数去空白、选择快照字段和按 value 查找，不处理缓存 TTL、锁或 Redis 异常。</p>
 */
@Service
@RequiredArgsConstructor
public class DictionaryQueryServiceImpl implements DictionaryQueryService {

    /** 字典快照缓存；本服务不直接碰 Redis，便于替换和单元测试。 */
    private final DictionarySnapshotCache dictionarySnapshotCache;

    /**
     * 返回某字典当前所有启用项，顺序沿用快照中数据库的排序。
     * 字典编码为空或字典不存在时返回空列表，而不是抛异常。
     */
    @Override
    public List<DictionaryItem> listEnabledItems(String dictCode) {
        DictionarySnapshot snapshot = snapshot(dictCode);
        return snapshot.enabledItems();
    }

    /**
     * 校验“这个值是不是该字典当前启用的合法选项”。
     * 输入值先去除首尾空白；空值、字典不存在、选项已停用都明确返回 false。
     */
    @Override
    public boolean containsEnabledValue(String dictCode, String itemValue) {
        String normalizedValue = normalize(itemValue);
        return normalizedValue != null
                && findEnabledItem(snapshot(dictCode), normalizedValue).isPresent();
    }

    /**
     * 把启用中的字典值翻译成显示名称；只用于“当前可选项”的回显。
     * 如果查历史停用值，应改用 {@link #findDisplayName(String, String)}。
     */
    @Override
    public Optional<String> findEnabledName(String dictCode, String itemValue) {
        String normalizedValue = normalize(itemValue);
        if (normalizedValue == null) {
            return Optional.empty();
        }
        return findEnabledItem(snapshot(dictCode), normalizedValue)
                .map(DictionaryItem::name);
    }

    /**
     * 查询任意已知字典值的显示名称，包含历史已停用项。
     *
     * <p>“字典类型不存在”和“字典存在但没有这个值”是两回事：前者整个快照不存在，
     * 直接返回空；后者只说明 map 中没有这个键。该方法不会把未知值伪装成合法项。</p>
     */
    @Override
    public Optional<String> findDisplayName(String dictCode, String itemValue) {
        String normalizedValue = normalize(itemValue);
        if (normalizedValue == null) {
            return Optional.empty();
        }
        DictionarySnapshot snapshot = snapshot(dictCode);
        return snapshot.exists()
                ? Optional.ofNullable(snapshot.displayNames().get(normalizedValue))
                : Optional.empty();
    }

    /**
     * 返回该字典“值 → 显示名称”的完整只读映射副本，供导入历史数据时批量翻译。
     * 返回新的可变 {@link LinkedHashMap}，调用方修改它不会污染缓存内的不可变快照。
     */
    @Override
    public Map<String, String> listDisplayNames(String dictCode) {
        DictionarySnapshot snapshot = snapshot(dictCode);
        return snapshot.exists()
                ? new LinkedHashMap<>(snapshot.displayNames())
                : Map.of();
    }

    /** 空编码不发缓存查询，直接拿“缺失哨兵”；非空编码统一从缓存入口取快照。 */
    private DictionarySnapshot snapshot(String dictCode) {
        String normalizedCode = normalize(dictCode);
        return normalizedCode == null
                ? DictionarySnapshot.missing()
                : dictionarySnapshotCache.getSnapshot(normalizedCode);
    }

    /**
     * 在“仅启用项”列表中按 code 查找。
     * 缓存已经保证列表不可变，这里只做内存线性扫描；单字典选项通常很少，不需要再查库。
     */
    private Optional<DictionaryItem> findEnabledItem(
            DictionarySnapshot snapshot,
            String normalizedValue
    ) {
        if (!snapshot.exists()) {
            return Optional.empty();
        }
        return snapshot.enabledItems().stream()
                .filter(item -> normalizedValue.equals(item.code()))
                .findFirst();
    }

    /**
     * 统一清洗查询参数：null、空串和纯空白都视为“没传”，其余只去掉首尾空白。
     * 保留字典 value 原有的大小写，不做大小写无关匹配，避免把编码规则偷偷改掉。
     */
    private String normalize(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
