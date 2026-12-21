package com.campus.contest.module.work;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class WorkSubmissionPermissionSeedTest {

    private static final Path REPOSITORY_ROOT = Path.of("..").toAbsolutePath().normalize();

    @Test
    void scopedAdminsAndTeachersCanViewAndDownloadFormalWorks() throws Exception {
        String seed = Files.readString(
                REPOSITORY_ROOT.resolve(
                        "docs/sql/2026-12-06-work-submission-permissions-seed.sql"
                ),
                StandardCharsets.UTF_8
        );

        assertThat(seed).contains(
                "'TEACHER'",
                "'ADMIN'",
                "'SCHOOL_ADMIN'",
                "'PROVINCE_ADMIN'",
                "'NATIONAL_ADMIN'",
                "'EVENT_MANAGER'",
                "'file:download'"
        );
    }

    @Test
    void rollbackRemovesOnlyNewFormalDownloadRoleMappings() throws Exception {
        String rollback = Files.readString(
                REPOSITORY_ROOT.resolve(
                        "docs/sql/2026-12-06-work-submission-rollback.sql"
                ),
                StandardCharsets.UTF_8
        );

        assertThat(rollback)
                .contains("m.perms = 'file:download'")
                .contains("'TEACHER'", "'SCHOOL_ADMIN'", "'PROVINCE_ADMIN'");
    }
}
