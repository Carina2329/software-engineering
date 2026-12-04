package com.campus.contest.searchsync.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SyncSettingsTest {

    @Test
    void readsPublicEnvironmentNamesAndArguments() {
        SyncSettings settings = SyncSettings.from(
                new String[]{"--batch-size", "250", "--keep-old-indices=true"},
                Map.of(
                        "MYSQL_URL", "jdbc:mysql://localhost/contest_db",
                        "MYSQL_USERNAME", "root",
                        "MYSQL_PASSWORD", "secret",
                        "SEARCH_ELASTICSEARCH_URIS", "http://127.0.0.1:9200,http://es:9200",
                        "SEARCH_CONTEST_ALIAS", "contest_search_live",
                        "SEARCH_ES_CONNECT_TIMEOUT", "4s",
                        "SEARCH_ES_SOCKET_TIMEOUT", "1500ms"
                )
        );

        assertThat(settings.getMysqlUrl()).isEqualTo("jdbc:mysql://localhost/contest_db");
        assertThat(settings.getElasticsearchUris()).containsExactly(
                "http://127.0.0.1:9200",
                "http://es:9200"
        );
        assertThat(settings.getAlias()).isEqualTo("contest_search_live");
        assertThat(settings.getConnectTimeout()).isEqualTo(Duration.ofSeconds(4));
        assertThat(settings.getRequestTimeout()).isEqualTo(Duration.ofMillis(1500));
        assertThat(settings.getBatchSize()).isEqualTo(250);
        assertThat(settings.isKeepOldIndices()).isTrue();
    }

    @Test
    void rejectsUnsafeAlias() {
        assertThatThrownBy(() -> new SyncSettings(
                "jdbc:mysql://localhost/contest_db",
                "root",
                "secret",
                java.util.List.of("http://localhost:9200"),
                null,
                null,
                "bad alias",
                Duration.ofSeconds(3),
                Duration.ofSeconds(10),
                500,
                false
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported characters");
    }
}
