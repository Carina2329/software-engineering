package com.campus.contest.module.review;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ReviewPermissionSeedTest {

    private static final Path REPOSITORY_ROOT = Path.of("..").toAbsolutePath().normalize();

    @Test
    void reviewerCanDownloadAssignedBlindMaterialsThroughEp050() throws Exception {
        String seed = Files.readString(
                REPOSITORY_ROOT.resolve(
                        "docs/sql/2026-12-10-work-review-stage3-permissions-seed.sql"
                ),
                StandardCharsets.UTF_8
        );
        int reviewerGrant = seed.indexOf("WHERE r.role_code = 'REVIEWER'");

        assertThat(reviewerGrant).isGreaterThan(0);
        assertThat(seed.substring(0, reviewerGrant)).contains(
                "'review:assignment:view'",
                "'review:score:submit'",
                "'file:download'"
        );
    }

    @Test
    void rollbackRemovesReviewerDownloadGrantCreatedByThisSeed() throws Exception {
        String rollback = Files.readString(
                REPOSITORY_ROOT.resolve(
                        "docs/sql/2026-12-10-work-review-stage3-rollback.sql"
                ),
                StandardCharsets.UTF_8
        );

        assertThat(rollback)
                .contains("r.role_code = 'REVIEWER'")
                .contains("m.perms = 'file:download'");
    }
}
