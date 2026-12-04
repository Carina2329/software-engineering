package com.campus.contest.searchsync.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public final class MappingDefinition {

    public static final String RESOURCE =
            "/elasticsearch/contest_search_v1.json";

    private MappingDefinition() {
    }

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
