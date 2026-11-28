package com.campus.contest.module.system.service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 启用状态字典的公共只读查询能力。
 */
public interface DictionaryQueryService {

    /**
     * 按字典编码查询全部启用项，按配置顺序返回。
     */
    List<DictionaryItem> listEnabledItems(String dictCode);

    /**
     * 判断指定取值是否属于启用字典。
     */
    boolean containsEnabledValue(String dictCode, String itemValue);

    /**
     * 根据字典编码和取值查询启用项的展示名称。
     */
    Optional<String> findEnabledName(String dictCode, String itemValue);

    /**
     * 查询历史数据展示名称，包含已停用但未删除的字典项。
     * 仅用于已存在业务数据的回显，不能用于可选项和资格判断。
     */
    Optional<String> findDisplayName(String dictCode, String itemValue);

    /**
     * 批量查询历史数据展示名称，包含已停用但未删除的字典项，按字典顺序返回。
     */
    Map<String, String> listDisplayNames(String dictCode);

    record DictionaryItem(String id, String code, String name, Integer sortNo) {

        public DictionaryItem(String id, String code, String name) {
            this(id, code, name, null);
        }
    }
}
