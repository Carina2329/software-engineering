package com.campus.contest.module.contest;

import com.campus.contest.support.NewDatabaseMysqlTestDatabase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 校验 README 的新库初始化顺序覆盖完整评审阶段迁移和最终清理。 */
class NewDatabaseInitManifestTest {

    @Test
    @DisplayName("新库初始化清单按依赖顺序包含评审迁移并清理旧材料模型")
    void freshInstallIncludesReviewMigrationsInDependencyOrder() throws Exception {
        List<String> files = NewDatabaseMysqlTestDatabase.readFreshInstallSqlFiles();

        assertThat(files).doesNotHaveDuplicates();
        assertThat(files).containsSubsequence(
                "2026-11-20-auth-dev-seed.sql",
                "2026-12-06-work-submission-foundation.sql",
                "2026-12-06-work-submission-permissions-seed.sql",
                "2026-12-09-work-review-scoring-preflight.sql",
                "2026-12-10-work-review-scoring-foundation.sql",
                "2026-12-10-work-review-scoring-backfill.sql",
                "2026-12-10-work-review-stage3.sql",
                "2026-12-10-work-review-stage3-permissions-seed.sql",
                "2026-12-12-work-review-stage4.sql",
                "2026-12-19-work-review-scoring-legacy-url-integrity.sql",
                "2026-12-10-work-review-scoring-cleanup.sql",
                "2026-12-16-operation-log-permission-seed.sql"
        );
        assertThat(files).noneMatch(file -> file.contains("rollback"));
        assertThat(files).allSatisfy(file ->
                assertThat(NewDatabaseMysqlTestDatabase.sqlRoot().resolve(file))
                        .isRegularFile()
        );
    }
}