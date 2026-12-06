package com.campus.contest.module.work.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("work_submission")
public class WorkSubmissionDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long teamId;
    private Long editionId;
    private Long registrationId;
    private Integer versionNo;
    private Integer status;
    private String workTitle;
    private String summary;
    private Long trackIdSnapshot;
    private String trackNameSnapshot;
    private String topicModeSnapshot;
    private String singleTopicTitleSnapshot;
    private String singleTopicDescriptionSnapshot;
    private Long topicId;
    private String topicCodeSnapshot;
    private String topicNameSnapshot;
    private String topicDescriptionSnapshot;
    private String projectName;
    private String projectDirection;
    private String projectDescription;
    private String techKeywords;
    private String innovationSummary;
    private String demoVideoUrl;
    private String gitRepoUrl;
    private LocalDateTime submitTime;
    private LocalDateTime lockTime;
    private LocalDateTime withdrawnAt;
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    @TableLogic
    private Integer deleted;
    private LocalDateTime deletedAt;
    @Version
    private Integer version;
}
