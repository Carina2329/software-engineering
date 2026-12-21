package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 编辑竞赛系列接口的请求体；未传字段表示保持原值，version 用于阻止并发覆盖。 */
@Data
public class ContestUpdateRequest {

    /** 新名称；只更新非 null 字段，长度在 Bean Validation 和服务层双重约束。 */
    @Size(min = 1, max = 128)
    @JsonProperty("contest_name")
    private String contestName;

    /** 新级别；服务层解析为 ContestLevel。 */
    @JsonProperty("level")
    private String level;

    /** 新分类编码；必须命中已启用的分类字典项。 */
    @Size(max = 32)
    @JsonProperty("category")
    private String category;

    /** 新主办方；传入空字符串可按服务层规则清空。 */
    @Size(max = 128)
    @JsonProperty("organizer")
    private String organizer;

    /** 新简介。 */
    @Size(max = 1000)
    @JsonProperty("intro")
    private String intro;

    /** 新系列编码；仍需满足格式且不能与其他竞赛重复。 */
    @Size(min = 1, max = 32)
    @JsonProperty("series_code")
    private String seriesCode;

    /** 客户端读取到的旧版本号；数据库更新时由乐观锁校验，不一致返回版本冲突。 */
    @NotNull
    @JsonProperty("version")
    private Integer version;
}
