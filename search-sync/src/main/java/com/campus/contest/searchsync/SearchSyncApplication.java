package com.campus.contest.searchsync;

import com.campus.contest.searchsync.config.SyncSettings;
import com.campus.contest.searchsync.db.JdbcContestSearchSource;
import com.campus.contest.searchsync.document.ContestDocumentMapper;
import com.campus.contest.searchsync.elasticsearch.HttpSearchIndexClient;
import com.campus.contest.searchsync.elasticsearch.JsonSupport;
import com.campus.contest.searchsync.service.BootstrapResult;
import com.campus.contest.searchsync.service.SearchIndexBootstrapService;

import java.time.Clock;
import java.util.UUID;

public final class SearchSyncApplication {

    private SearchSyncApplication() {
    }

    public static void main(String[] args) throws Exception {
        SyncSettings settings;
        try {
            settings = SyncSettings.fromEnvironment(args);
        } catch (SyncSettings.HelpRequestedException exception) {
            printUsage();
            return;
        }

        HttpSearchIndexClient client = new HttpSearchIndexClient(settings);
        SearchIndexBootstrapService service = new SearchIndexBootstrapService(
                new JdbcContestSearchSource(settings),
                client,
                new ContestDocumentMapper(),
                Clock.systemUTC(),
                () -> UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                settings.getAlias(),
                settings.getBatchSize(),
                settings.isKeepOldIndices()
        );

        if (!client.ping()) {
            throw new IllegalStateException("Elasticsearch is not reachable");
        }
        BootstrapResult result = service.rebuild();
        System.out.println(
                JsonSupport.mapper()
                        .writerWithDefaultPrettyPrinter()
                        .writeValueAsString(result)
        );
    }

    private static void printUsage() {
        System.out.println("""
                Full rebuild of the contest search index.

                Required environment:
                  MYSQL_URL
                  MYSQL_USERNAME
                  MYSQL_PASSWORD
                  SEARCH_ELASTICSEARCH_URIS

                Optional environment:
                  SEARCH_CONTEST_ALIAS (default contest_search_live)
                  SEARCH_ES_CONNECT_TIMEOUT (example 3s)
                  SEARCH_ES_SOCKET_TIMEOUT (example 10s)
                  SEARCH_ES_USERNAME / SEARCH_ES_PASSWORD

                Arguments:
                  --batch-size=500
                  --keep-old-indices=true
                  --help
                """);
    }
}
