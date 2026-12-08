-- 作品提交、版本管理与材料配置（MySQL 8.0）
-- 前置：
--   1. 已执行 2026-11-24-team-registration-foundation.sql
--   2. work_submission、work_file 尚无业务数据
-- 本脚本不会清理或覆盖已有作品数据；检测到旧作品数据时安全中止。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_work_submission_preconditions//
CREATE PROCEDURE assert_work_submission_preconditions()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE()
      AND table_name = 'team_registration'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'team_registration must exist before work submission migration';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE()
      AND table_name = 'work_submission'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE()
      AND table_name = 'work_file'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'work_submission and work_file must exist before migration';
  END IF;

  IF EXISTS (SELECT 1 FROM work_submission LIMIT 1)
      OR EXISTS (SELECT 1 FROM work_file LIMIT 1) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'legacy work data exists; back up data and migrate it manually';
  END IF;
END//
DELIMITER ;

CALL assert_work_submission_preconditions();
DROP PROCEDURE assert_work_submission_preconditions;

CREATE TABLE edition_work_policy (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  edition_id BIGINT NOT NULL COMMENT '届次',
  main_material_mode VARCHAR(16) NOT NULL DEFAULT 'OPTIONAL'
    COMMENT '主作品文件模式：DISABLED/OPTIONAL/REQUIRED',
  main_material_name VARCHAR(64) DEFAULT NULL COMMENT '主作品文件名称',
  main_material_extensions VARCHAR(128) DEFAULT NULL COMMENT '允许扩展名，逗号分隔',
  main_material_max_mb INT DEFAULT NULL COMMENT '主作品文件大小上限 MiB',
  code_archive_mode VARCHAR(16) NOT NULL DEFAULT 'OPTIONAL'
    COMMENT '代码包模式：DISABLED/OPTIONAL/REQUIRED',
  code_archive_extensions VARCHAR(128) DEFAULT NULL COMMENT '代码包允许扩展名',
  code_archive_max_mb INT DEFAULT NULL COMMENT '代码包大小上限 MiB',
  demo_video_mode VARCHAR(16) NOT NULL DEFAULT 'OPTIONAL'
    COMMENT '演示视频链接模式：DISABLED/OPTIONAL/REQUIRED',
  demo_video_max_length INT DEFAULT NULL COMMENT '演示视频 URL 最大长度',
  git_repo_mode VARCHAR(16) NOT NULL DEFAULT 'OPTIONAL'
    COMMENT 'Git 仓库模式：DISABLED/OPTIONAL/REQUIRED',
  git_repo_max_length INT DEFAULT NULL COMMENT 'Git 仓库 URL 最大长度',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by BIGINT NOT NULL,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  updated_by BIGINT DEFAULT NULL,
  version INT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_edition_work_policy (edition_id),
  CONSTRAINT chk_work_policy_main_mode CHECK (
    main_material_mode IN ('DISABLED', 'OPTIONAL', 'REQUIRED')
  ),
  CONSTRAINT chk_work_policy_code_mode CHECK (
    code_archive_mode IN ('DISABLED', 'OPTIONAL', 'REQUIRED')
  ),
  CONSTRAINT chk_work_policy_video_mode CHECK (
    demo_video_mode IN ('DISABLED', 'OPTIONAL', 'REQUIRED')
  ),
  CONSTRAINT chk_work_policy_repo_mode CHECK (
    git_repo_mode IN ('DISABLED', 'OPTIONAL', 'REQUIRED')
  ),
  CONSTRAINT chk_work_policy_main_max CHECK (
    main_material_max_mb IS NULL OR main_material_max_mb BETWEEN 1 AND 5000
  ),
  CONSTRAINT chk_work_policy_code_max CHECK (
    code_archive_max_mb IS NULL OR code_archive_max_mb BETWEEN 1 AND 5000
  ),
  CONSTRAINT chk_work_policy_video_length CHECK (
    demo_video_max_length IS NULL OR demo_video_max_length BETWEEN 1 AND 1000
  ),
  CONSTRAINT chk_work_policy_repo_length CHECK (
    git_repo_max_length IS NULL OR git_repo_max_length BETWEEN 1 AND 1000
  ),
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
  COMMENT='届次作品材料配置';

ALTER TABLE work_submission
  ADD COLUMN registration_id BIGINT NOT NULL COMMENT '终审通过报名轮次' AFTER edition_id,
  ADD COLUMN work_title VARCHAR(128) DEFAULT NULL COMMENT '作品标题' AFTER status,
  ADD COLUMN track_id_snapshot BIGINT DEFAULT NULL COMMENT '报名赛道快照' AFTER summary,
  ADD COLUMN track_name_snapshot VARCHAR(128) DEFAULT NULL COMMENT '报名赛道名称快照' AFTER track_id_snapshot,
  ADD COLUMN topic_mode_snapshot VARCHAR(32) DEFAULT NULL COMMENT '内容模式快照' AFTER track_name_snapshot,
  ADD COLUMN single_topic_title_snapshot VARCHAR(128) DEFAULT NULL COMMENT '统一主题标题快照' AFTER topic_mode_snapshot,
  ADD COLUMN single_topic_description_snapshot VARCHAR(512) DEFAULT NULL COMMENT '统一主题说明快照' AFTER single_topic_title_snapshot,
  ADD COLUMN topic_id BIGINT DEFAULT NULL COMMENT '固定赛题' AFTER single_topic_description_snapshot,
  ADD COLUMN topic_code_snapshot VARCHAR(32) DEFAULT NULL COMMENT '固定赛题编码快照' AFTER topic_id,
  ADD COLUMN topic_name_snapshot VARCHAR(128) DEFAULT NULL COMMENT '固定赛题名称快照' AFTER topic_code_snapshot,
  ADD COLUMN topic_description_snapshot VARCHAR(512) DEFAULT NULL COMMENT '固定赛题说明快照' AFTER topic_name_snapshot,
  ADD COLUMN project_name VARCHAR(128) DEFAULT NULL COMMENT '自拟项目名称' AFTER topic_description_snapshot,
  ADD COLUMN project_direction VARCHAR(64) DEFAULT NULL COMMENT '自拟项目方向' AFTER project_name,
  ADD COLUMN project_description VARCHAR(1000) DEFAULT NULL COMMENT '自拟项目简介' AFTER project_direction,
  ADD COLUMN tech_keywords VARCHAR(512) DEFAULT NULL COMMENT '技术关键字' AFTER project_description,
  ADD COLUMN innovation_summary VARCHAR(500) DEFAULT NULL COMMENT '创新点简述' AFTER tech_keywords,
  ADD COLUMN demo_video_url VARCHAR(1000) DEFAULT NULL COMMENT '演示视频 URL' AFTER innovation_summary,
  ADD COLUMN git_repo_url VARCHAR(1000) DEFAULT NULL COMMENT 'Git 仓库 URL' AFTER demo_video_url,
  ADD COLUMN withdrawn_at DATETIME DEFAULT NULL COMMENT '撤回时间' AFTER lock_time,
  DROP INDEX uk_submission_version,
  MODIFY COLUMN status TINYINT NOT NULL DEFAULT 0
    COMMENT '0=DRAFT,1=SUBMITTED,2=WITHDRAWN',
  ADD UNIQUE KEY uk_submission_registration_version (registration_id, version_no),
  ADD KEY idx_submission_registration (registration_id),
  ADD CONSTRAINT chk_work_submission_status CHECK (status BETWEEN 0 AND 2);

ALTER TABLE work_submission
  ADD COLUMN active_draft_registration_id BIGINT
    GENERATED ALWAYS AS (
      CASE WHEN deleted = 0 AND status = 0 THEN registration_id ELSE NULL END
    ) STORED,
  ADD COLUMN active_submitted_registration_id BIGINT
    GENERATED ALWAYS AS (
      CASE WHEN deleted = 0 AND status = 1 THEN registration_id ELSE NULL END
    ) STORED,
  ADD UNIQUE KEY uk_submission_active_draft (active_draft_registration_id),
  ADD UNIQUE KEY uk_submission_active_submitted (active_submitted_registration_id);

CREATE TABLE work_content_lock (
  id BIGINT NOT NULL AUTO_INCREMENT,
  registration_id BIGINT NOT NULL,
  track_id_snapshot BIGINT NOT NULL,
  locked_topic_id BIGINT NOT NULL,
  locked_topic_code_snapshot VARCHAR(32) NOT NULL,
  locked_topic_name_snapshot VARCHAR(128) NOT NULL,
  locked_at DATETIME NOT NULL,
  UNIQUE KEY uk_work_content_lock_registration (registration_id),
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
  COMMENT='PRESET_TOPICS 报名首次提交后的固定赛题锁';

ALTER TABLE work_file
  ADD COLUMN created_by BIGINT NOT NULL COMMENT '关联操作人' AFTER created_at,
  ADD COLUMN version INT NOT NULL DEFAULT 0 COMMENT '乐观锁' AFTER created_by,
  ADD CONSTRAINT chk_work_file_type CHECK (file_type IN (1, 2));

INSERT INTO edition_work_policy
  (edition_id, main_material_mode, main_material_name, main_material_extensions,
   main_material_max_mb, code_archive_mode, code_archive_extensions,
   code_archive_max_mb, demo_video_mode, demo_video_max_length,
   git_repo_mode, git_repo_max_length, created_at, created_by,
   updated_at, updated_by, version)
SELECT e.id, 'OPTIONAL', '作品主文件', 'pdf,doc,docx', 50,
       'OPTIONAL', 'zip', 500, 'OPTIONAL', 1000,
       'OPTIONAL', 500, NOW(), COALESCE(e.created_by, 0), NOW(),
       COALESCE(e.updated_by, e.created_by, 0), 0
FROM contest_edition e
LEFT JOIN edition_work_policy p ON p.edition_id = e.id
WHERE p.id IS NULL;
