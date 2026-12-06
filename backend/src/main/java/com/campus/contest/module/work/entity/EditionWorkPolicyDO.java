package com.campus.contest.module.work.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import com.campus.contest.module.work.enums.WorkMaterialMode;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("edition_work_policy")
public class EditionWorkPolicyDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long editionId;
    private String mainMaterialMode;
    private String mainMaterialName;
    private String mainMaterialExtensions;
    private Integer mainMaterialMaxMb;
    private String codeArchiveMode;
    private String codeArchiveExtensions;
    private Integer codeArchiveMaxMb;
    private String demoVideoMode;
    private Integer demoVideoMaxLength;
    private String gitRepoMode;
    private Integer gitRepoMaxLength;
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    @Version
    private Integer version;

    public static EditionWorkPolicyDO defaults(
            Long editionId,
            Long operatorId,
            LocalDateTime now
    ) {
        EditionWorkPolicyDO policy = new EditionWorkPolicyDO();
        policy.setEditionId(editionId);
        policy.setMainMaterialMode(WorkMaterialMode.OPTIONAL.name());
        policy.setMainMaterialName("作品主文件");
        policy.setMainMaterialExtensions("pdf,doc,docx");
        policy.setMainMaterialMaxMb(50);
        policy.setCodeArchiveMode(WorkMaterialMode.OPTIONAL.name());
        policy.setCodeArchiveExtensions("zip");
        policy.setCodeArchiveMaxMb(500);
        policy.setDemoVideoMode(WorkMaterialMode.OPTIONAL.name());
        policy.setDemoVideoMaxLength(1000);
        policy.setGitRepoMode(WorkMaterialMode.OPTIONAL.name());
        policy.setGitRepoMaxLength(500);
        policy.setCreatedAt(now);
        policy.setCreatedBy(operatorId);
        policy.setUpdatedAt(now);
        policy.setUpdatedBy(operatorId);
        policy.setVersion(0);
        return policy;
    }
}
