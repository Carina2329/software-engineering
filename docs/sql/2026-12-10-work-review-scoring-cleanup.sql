-- 作品固定材料旧结构清理草案（MySQL 8.0）
-- 版本：1.0.0（2026-12-10）
-- 执行时机：阶段 7，确认后端和前端已完全停止读写旧模型后执行。
-- 安全规则：
--   1. 清理前依次执行 preflight、最后一次幂等 backfill，以及独立的
--      2026-12-19-work-review-scoring-legacy-url-integrity.sql 校验。
--      cleanup 自身的检查只验证动态材料映射，不代替历史 URL 内容完整性校验。
--   2. 不删除 work_submission、work_submission_material、work_file、
--      file、review_rubric、review_assignment 或 review_score 业务行。
--   3. 只移除已停用的旧字段、旧约束和 edition_work_policy 表。
--   4. DDL 会隐式提交，执行前必须完成数据库备份。
--   5. cleanup 是旧模型兼容窗口的终点；执行后不能再运行依赖旧列或旧表的 backfill。
--
-- 【大白话理解】新系统已完全改读动态材料，且回填、URL 完整性复核都通过后，这里才拆旧脚手架。
-- 它做三件事：先断言“新动态映射确实齐全、没有遗漏/冲突”；再逐项删除旧索引、旧检查约束、
-- work_file 的 submission_id/file_type、work_submission 的两个固定 URL 列以及 edition_work_policy；
-- 最后再次检查新结构仍在、业务行没有被误删。每项删除前都查 information_schema，已删则跳过，
-- 因此重复调用不会因“列不存在”报错。注意 DROP/ALTER 会隐式提交，失败时不是自动回滚整个脚本，
-- 而是靠开始前备份和 cleanup 的冲突预检把风险挡住。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_work_review_cleanup_safe//
CREATE PROCEDURE assert_work_review_cleanup_safe()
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
        'dynamic work material tables are missing; cleanup aborted';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'submission_material_id'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work_file.submission_material_id is missing; cleanup aborted';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM work_file wf
      LEFT JOIN work_submission_material material
        ON material.id = wf.submission_material_id
       AND material.deleted = 0
     WHERE wf.submission_material_id IS NULL
        OR material.id IS NULL
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work_file contains an invalid dynamic material mapping; cleanup aborted';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM work_file wf
      JOIN work_submission_material material
        ON material.id = wf.submission_material_id
     WHERE wf.submission_id IS NOT NULL
       AND wf.submission_id <> material.submission_id
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'legacy work_file submission_id conflicts with the dynamic material snapshot';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM work_submission ws
      JOIN edition_work_config config
        ON config.edition_id = ws.edition_id
      LEFT JOIN edition_work_material material
        ON material.config_id = config.id
       AND material.deleted = 0
       AND material.material_mode <> 'DISABLED'
      LEFT JOIN work_submission_material snapshot
        ON snapshot.submission_id = ws.id
       AND snapshot.edition_material_id = material.id
       AND snapshot.deleted = 0
     GROUP BY ws.id
    HAVING COUNT(DISTINCT material.id) <> COUNT(DISTINCT snapshot.edition_material_id)
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'a work submission is missing one or more active dynamic material snapshots';
  END IF;
END//
DELIMITER ;

-- 第一道门：只验证新结构完整、映射无缺口；任何违规都以异常停住，不执行后面的破坏性 DDL。
CALL assert_work_review_cleanup_safe();
DROP PROCEDURE assert_work_review_cleanup_safe;

DELIMITER //
-- 实际拆除旧结构：先删旧索引/约束再删列，避免被依赖关系挡住；每个动作都带存在性判断保证幂等。
DROP PROCEDURE IF EXISTS drop_legacy_work_material_structure//
CREATE PROCEDURE drop_legacy_work_material_structure()
BEGIN
  ALTER TABLE work_file
    MODIFY COLUMN submission_material_id BIGINT NOT NULL
      COMMENT '动态材料快照；阶段 7 后不再兼容旧固定材料写入';

  IF EXISTS (
    SELECT 1 FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND index_name = 'uk_work_file_type'
  ) THEN
    ALTER TABLE work_file DROP INDEX uk_work_file_type;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'work_file'
       AND constraint_name = 'chk_work_file_type'
       AND constraint_type = 'CHECK'
  ) THEN
    ALTER TABLE work_file DROP CHECK chk_work_file_type;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'file_type'
  ) THEN
    ALTER TABLE work_file DROP COLUMN file_type;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'submission_id'
  ) THEN
    ALTER TABLE work_file DROP COLUMN submission_id;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_submission'
       AND column_name = 'demo_video_url'
  ) THEN
    ALTER TABLE work_submission DROP COLUMN demo_video_url;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_submission'
       AND column_name = 'git_repo_url'
  ) THEN
    ALTER TABLE work_submission DROP COLUMN git_repo_url;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'edition_work_policy'
  ) THEN
    DROP TABLE edition_work_policy;
  END IF;
END//
DELIMITER ;

-- 第二道门：执行拆除。其后不能再运行依赖旧列或旧表的 backfill/rollback。
CALL drop_legacy_work_material_structure();
DROP PROCEDURE drop_legacy_work_material_structure;

DELIMITER //
-- 收尾验收：确认旧列/旧表确已移除，且新 work_file.submission_material_id 仍存在并为 NOT NULL；
-- 本脚本只做结构断言、不删除业务行，最终 SELECT 的文案也明确记录“未删除业务行”。
DROP PROCEDURE IF EXISTS assert_work_review_cleanup_result//
CREATE PROCEDURE assert_work_review_cleanup_result()
BEGIN
  IF EXISTS (
    SELECT 1
      FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name IN ('submission_id', 'file_type')
  ) OR EXISTS (
    SELECT 1
      FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_submission'
       AND column_name IN ('demo_video_url', 'git_repo_url')
  ) OR EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'edition_work_policy'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'cleanup result contains a remaining legacy work material column or table';
  END IF;

  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'submission_material_id'
       AND is_nullable = 'NO'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'cleanup result requires work_file.submission_material_id to be NOT NULL';
  END IF;
END//
DELIMITER ;

CALL assert_work_review_cleanup_result();
DROP PROCEDURE assert_work_review_cleanup_result;

SELECT 'work_review_scoring_cleanup_completed_without_business_row_deletion' AS cleanup_result;
