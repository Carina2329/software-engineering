package com.campus.contest.searchsync.elasticsearch;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * search-sync 的统一 JSON 配置。
 *
 * <p>SNAKE_CASE 与 ES mapping 对齐；JavaTimeModule 支持 OffsetDateTime；
 * 时间保留 ISO 字符串而不是数字时间戳，便于直接查看证据和调试。</p>
 */
public final class JsonSupport {

    private JsonSupport() {
    }

    /** 每次需要时创建同配置 mapper，避免全局可变 ObjectMapper 被意外修改。 */
    public static ObjectMapper mapper() {
        // - JavaTimeModule：支持 OffsetDateTime/Instant 等时间类型
        // - SNAKE_CASE：Java 字段 editionId 写成 ES mapping 的 edition_id
        // - WRITE_DATES_AS_TIMESTAMPS 关闭：时间写成 ISO 字符串，便于排查和兼容 ES date
        // - FAIL_ON_UNKNOWN_PROPERTIES 关闭：读取旧/新文档时允许额外字段，避免无谓失败
        // - ACCEPT_CASE_INSENSITIVE_ENUMS 开启：枚举解析更宽容
        return JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
                .build();
    }
}
