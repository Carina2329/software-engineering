package com.campus.contest.module.work.vo;

import com.campus.contest.module.work.entity.EditionWorkPolicyDO;
import com.campus.contest.module.work.enums.WorkMaterialMode;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

public record EditionWorkPolicyVO(
        @JsonProperty("edition_id") String editionId,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("main_material_mode") String mainMaterialMode,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("main_material_name") String mainMaterialName,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("main_material_extensions") String mainMaterialExtensions,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("main_material_max_mb") Integer mainMaterialMaxMb,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("code_archive_mode") String codeArchiveMode,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("code_archive_extensions") String codeArchiveExtensions,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("code_archive_max_mb") Integer codeArchiveMaxMb,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("demo_video_mode") String demoVideoMode,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("demo_video_max_length") Integer demoVideoMaxLength,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("git_repo_mode") String gitRepoMode,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("git_repo_max_length") Integer gitRepoMaxLength,
        int version,
        @JsonProperty("config_frozen") boolean configFrozen
) {

    public static EditionWorkPolicyVO from(EditionWorkPolicyDO policy, boolean frozen) {
        return new EditionWorkPolicyVO(
                String.valueOf(policy.getEditionId()),
                policy.getMainMaterialMode(),
                policy.getMainMaterialName(),
                policy.getMainMaterialExtensions(),
                policy.getMainMaterialMaxMb(),
                policy.getCodeArchiveMode(),
                policy.getCodeArchiveExtensions(),
                policy.getCodeArchiveMaxMb(),
                policy.getDemoVideoMode(),
                policy.getDemoVideoMaxLength(),
                policy.getGitRepoMode(),
                policy.getGitRepoMaxLength(),
                policy.getVersion(),
                frozen
        );
    }

    public static EditionWorkPolicyVO fromStudent(
            EditionWorkPolicyDO policy,
            boolean frozen
    ) {
        boolean mainEnabled = enabled(policy.getMainMaterialMode());
        boolean codeEnabled = enabled(policy.getCodeArchiveMode());
        boolean videoEnabled = enabled(policy.getDemoVideoMode());
        boolean repoEnabled = enabled(policy.getGitRepoMode());
        return new EditionWorkPolicyVO(
                String.valueOf(policy.getEditionId()),
                mainEnabled ? policy.getMainMaterialMode() : null,
                mainEnabled ? policy.getMainMaterialName() : null,
                mainEnabled ? policy.getMainMaterialExtensions() : null,
                mainEnabled ? policy.getMainMaterialMaxMb() : null,
                codeEnabled ? policy.getCodeArchiveMode() : null,
                codeEnabled ? policy.getCodeArchiveExtensions() : null,
                codeEnabled ? policy.getCodeArchiveMaxMb() : null,
                videoEnabled ? policy.getDemoVideoMode() : null,
                videoEnabled ? policy.getDemoVideoMaxLength() : null,
                repoEnabled ? policy.getGitRepoMode() : null,
                repoEnabled ? policy.getGitRepoMaxLength() : null,
                policy.getVersion(),
                frozen
        );
    }

    private static boolean enabled(String mode) {
        return WorkMaterialMode.parse(mode) != WorkMaterialMode.DISABLED;
    }
}
