package com.campus.contest.module.work.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("work_content_lock")
public class WorkContentLockDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long registrationId;
    private Long trackIdSnapshot;
    private Long lockedTopicId;
    private String lockedTopicCodeSnapshot;
    private String lockedTopicNameSnapshot;
    private LocalDateTime lockedAt;
}
