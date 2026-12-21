package com.campus.contest.searchsync.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 从 JAR classpath 读取冻结 mapping JSON。
 * mapping 放在资源文件中，避免把大段 JSON 硬编码进 Java 字符串。
 */
public final class MappingDefinition {

    /** 冻结 mapping JSON 在 classpath 中的固定位置，随 search-sync JAR 一起打包。 */
    public static final String RESOURCE =
            "/elasticsearch/contest_search_v1.json";

    private MappingDefinition() {
    }

    /** 读取 UTF-8 JSON；资源缺失视为打包错误。 */
    public static String load() {
        try (InputStream stream = MappingDefinition.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing mapping resource " + RESOURCE);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to read mapping resource", exception);
        }
    }
}
