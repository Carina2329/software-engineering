-- 作品提交基础迁移回滚（MySQL 8.0）
-- 仅在确认 work_submission 与 work_file 均为空后执行。

SET NAMES utf8mb4;

DELIMITER //
DROP PROCEDURE IF EXISTS assert_work_submission_rollback_safe//
CREATE PROCEDURE assert_work_submission_rollback_safe()
BEGIN
  IF EXISTS (SELECT 1 FROM work_submission LIMIT 1)
      OR EXISTS (SELECT 1 FROM work_file LIMIT 1)
      OR EXISTS (SELECT 1 FROM work_content_lock LIMIT 1) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'work business data exists; rollback aborted';
  END IF;
END//
DELIMITER ;

CALL assert_work_submission_rollback_safe();
DROP PROCEDURE assert_work_submission_rollback_safe;

DELETE FROM sys_role_menu
WHERE menu_id IN (
  SELECT id FROM sys_menu
  WHERE perms IN (
    'submission:list',
    'submission:create',
    'submission:view',
    'submission:update',
    'submission:submit',
    'submission:file:add'
  )
);

DELETE srm
FROM sys_role_menu srm
JOIN sys_role r ON r.id = srm.role_id
JOIN sys_menu m ON m.id = srm.menu_id
WHERE m.perms = 'file:download'
  AND r.role_code IN (
    'TEACHER',
    'SCHOOL_ADMIN',
    'PROVINCE_ADMIN',
    'NATIONAL_ADMIN',
    'EVENT_MANAGER'
  );

DELETE FROM sys_menu
WHERE perms IN (
  'submission:list',
  'submission:create',
  'submission:view',
  'submission:update',
  'submission:submit',
  'submission:file:add'
);

DROP TABLE work_content_lock;

ALTER TABLE work_file
  DROP CONSTRAINT chk_work_file_type,
  DROP COLUMN version,
  DROP COLUMN created_by;

ALTER TABLE work_submission
  DROP CHECK chk_work_submission_status,
  DROP INDEX uk_submission_active_draft,
  DROP INDEX uk_submission_active_submitted,
  DROP INDEX uk_submission_registration_version,
  DROP INDEX idx_submission_registration,
  DROP COLUMN active_submitted_registration_id,
  DROP COLUMN active_draft_registration_id,
  DROP COLUMN withdrawn_at,
  DROP COLUMN git_repo_url,
  DROP COLUMN demo_video_url,
  DROP COLUMN innovation_summary,
  DROP COLUMN tech_keywords,
  DROP COLUMN project_description,
  DROP COLUMN project_direction,
  DROP COLUMN project_name,
  DROP COLUMN topic_description_snapshot,
  DROP COLUMN topic_name_snapshot,
  DROP COLUMN topic_code_snapshot,
  DROP COLUMN topic_id,
  DROP COLUMN single_topic_description_snapshot,
  DROP COLUMN single_topic_title_snapshot,
  DROP COLUMN topic_mode_snapshot,
  DROP COLUMN track_name_snapshot,
  DROP COLUMN track_id_snapshot,
  DROP COLUMN work_title,
  DROP COLUMN registration_id,
  MODIFY COLUMN status TINYINT NOT NULL DEFAULT 1 COMMENT '提交状态',
  ADD UNIQUE KEY uk_submission_version (team_id, version_no);

DROP TABLE edition_work_policy;
