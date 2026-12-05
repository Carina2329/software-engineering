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
                new String[]{
                        "--batch-size", "250",
                        "--keep-old-indices=true",
                        "--mode=incremental"
                },
                Map.ofEntries(
                        Map.entry("MYSQL_URL", "jdbc:mysql://localhost/contest_db"),
                        Map.entry("MYSQL_USERNAME", "root"),
                        Map.entry("MYSQL_PASSWORD", "secret"),
                        Map.entry("SEARCH_ELASTICSEARCH_URIS",
                                "http://127.0.0.1:9200,http://es:9200"),
                        Map.entry("SEARCH_CONTEST_ALIAS", "contest_search_live"),
                        Map.entry("SEARCH_ES_CONNECT_TIMEOUT", "4s"),
                        Map.entry("SEARCH_ES_SOCKET_TIMEOUT", "1500ms"),
                        Map.entry("SEARCH_CANAL_PORT", "11115"),
                        Map.entry("SEARCH_CANAL_DESTINATION", "search_test"),
                        Map.entry("SEARCH_CANAL_IDLE_EXIT_COUNT", "2")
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
        assertThat(settings.getMode()).isEqualTo(SyncMode.INCREMENTAL);
        assertThat(settings.getCanal().port()).isEqualTo(11115);
        assertThat(settings.getCanal().destination()).isEqualTo("search_test");
        assertThat(settings.getCanal().idleExitCount()).isEqualTo(2);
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
