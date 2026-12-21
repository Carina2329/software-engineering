package com.campus.contest.module.dashboard.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 数字大屏省份学校分布项。
 *
 * <p>对应一个有效省份编码及其下有效学校数量，省份名称取自 {@code CN_PROVINCE}
 * 字典项标签。</p>
 */
public record DashboardProvinceSchoolVO(
        /** 省份编码。 */
        @JsonProperty("province_code") String provinceCode,
        /** 省份名称（字典项标签）。 */
        @JsonProperty("province_name") String provinceName,
        /** 该省份下有效学校数量。 */
        @JsonProperty("school_count") long schoolCount
) {
}
