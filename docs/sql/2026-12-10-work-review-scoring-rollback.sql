-- 作品动态材料阶段 1 回滚（MySQL 8.0）
-- 版本：1.0.0（2026-12-10）
-- 适用时机：仅在阶段 1 回填完成后、阶段 2 新业务写入开始前执行。
-- 安全规则：
--   1. 新动态模型已经产生新业务数据时中止，不自动丢弃数据。
--   2. 旧 work_file.submission_id/file_type 保留至最终清理，可无损恢复旧唯一约束。
--   3. 本脚本只适用于阶段 7 cleanup 之前的兼容窗口；cleanup 后旧列已移除，
--      应通过数据库备份恢复或前向修复处理，不得再依赖本回滚脚本。
--   4. 回滚不删除 work_submission、work_file 或 file 业务行。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_work_review_stage_one_rollback_safe//
CREATE PROCEDURE assert_work_review_stage_one_rollback_safe()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE() AND table_name = 'edition_work_config'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE() AND table_name = 'edition_work_material'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE() AND table_name = 'work_submission_material'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'dynamic work material tables are missing; stage 1 rollback is not applicable';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'submission_material_id'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'submission_id'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'file_type'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work_file dynamic or legacy mapping columns are missing; rollback aborted';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM work_file
     WHERE submission_id IS NULL
        OR file_type IS NULL
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work_file contains new-model rows without legacy mapping; rollback aborted';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM work_submission_material
     WHERE created_by <> 0
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work_submission_material contains new business rows; rollback aborted';
  END IF;
END//
DELIMITER ;

CALL assert_work_review_stage_one_rollback_safe();
DROP PROCEDURE assert_work_review_stage_one_rollback_safe;

DELIMITER //
DROP PROCEDURE IF EXISTS restore_legacy_work_file_structure//
CREATE PROCEDURE restore_legacy_work_file_structure()
BEGIN
  IF EXISTS (
    SELECT 1 FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND index_name = 'uk_work_file_material_file'
  ) THEN
    ALTER TABLE work_file DROP INDEX uk_work_file_material_file;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND index_name = 'idx_work_file_submission_material'
  ) THEN
    ALTER TABLE work_file DROP INDEX idx_work_file_submission_material;
  END IF;

  ALTER TABLE work_file
    MODIFY COLUMN submission_id BIGINT NOT NULL COMMENT '所属提交版本',
    MODIFY COLUMN file_type TINYINT NOT NULL COMMENT '附件用途';

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND index_name = 'uk_work_file_type'
  ) THEN
    ALTER TABLE work_file
      ADD UNIQUE KEY uk_work_file_type (submission_id, file_type);
  END IF;

  ALTER TABLE work_file
    DROP COLUMN submission_material_id;
END//
DELIMITER ;

CALL restore_legacy_work_file_structure();
DROP PROCEDURE restore_legacy_work_file_structure;

DROP TABLE work_submission_material;
DROP TABLE edition_work_material;
DROP TABLE edition_work_config;

SELECT 'work_review_scoring_stage_one_rollback_completed' AS rollback_result;
