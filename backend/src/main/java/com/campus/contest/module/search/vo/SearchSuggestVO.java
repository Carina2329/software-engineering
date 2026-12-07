package com.campus.contest.module.search.vo;

import java.util.List;

/** EP-109 返回结构；无匹配时 items 为空数组。 */
public record SearchSuggestVO(List<SearchSuggestItemVO> items) {
}
