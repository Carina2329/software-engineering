package com.campus.contest.module.system.service.impl;

import com.campus.contest.module.system.service.DictionaryQueryService.DictionaryItem;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一个字典在某一时刻的只读快照，也是 Redis 中实际缓存的业务值。
 *
 * <p><b>为什么不是只缓存“值 → 名称”一个 Map：</b>字典有三类不同结果，必须区分：</p>
 * <ol>
 *   <li><b>字典不存在</b>：{@code exists = false}。这是“缺失哨兵”，缓存约 30 秒，
 *       防止有人反复查询不存在的编码时每次都打 MySQL；</li>
 *   <li><b>字典存在但没有启用项</b>：{@code exists = true}、列表为空。这是合法业务状态，
 *       不能和“不存在”混在一起；</li>
 *   <li><b>字典存在且有内容</b>：启用项列表用于下拉和合法性校验，完整名称表还保留历史停用项，
 *       用于旧数据回显。</li>
 * </ol>
 *
 * <p><b>不可变性：</b>快照会被多个请求线程同时读取，构造时把列表和 Map 都复制成不可变对象。
 * 这样某个调用方拿到快照后无法修改共享内容，也避免“缓存里的对象被悄悄改掉”的并发问题。</p>
 *
 * @param exists       字典类型在数据库中是否存在；false 仅代表“缺失哨兵”
 * @param enabledItems 仅启用项，按数据库 sort_no、id 排序；没有时为空列表
 * @param displayNames 所有字典值（含停用）的 code → name 映射，插入顺序稳定
 */
public record DictionarySnapshot(
        boolean exists,
        List<DictionaryItem> enabledItems,
        Map<String, String> displayNames
) {

    /**
     * 紧凑构造器：反序列化或普通构造后都先做防御性复制。
     * null 按空集合处理；{@code List.copyOf} 和 {@code Map.copyOf} 会拒绝 null 元素并冻结内容。
     */
    public DictionarySnapshot {
        enabledItems = enabledItems == null ? List.of() : List.copyOf(enabledItems);
        displayNames = displayNames == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(displayNames));
    }

    /**
     * 创建“字典类型不存在”的哨兵对象。它不是缓存缺失（cache miss）：
     * 缓存缺失表示 Redis 里没有键；missing 哨兵是已经查过 MySQL、确认类型不存在后写入的结果。
     */
    public static DictionarySnapshot missing() {
        return new DictionarySnapshot(false, List.of(), Map.of());
    }
}
