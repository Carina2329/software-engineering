-- 作品历史 URL 到动态材料快照的独立完整性校验（MySQL 8.0）
-- 版本：1.0.0（2026-12-19）
-- 执行时机：阶段 7 cleanup 之前，最后一次幂等 backfill 之后。
-- 前置：仍处于 cleanup 前兼容窗口，旧 URL 列与动态材料快照表均存在。
-- 规则：
--   1. 只读校验，不修改业务数据。
--   2. 非空 demo_video_url 必须对应届次内启用的“演示视频”URL 材料快照。
--   3. 非空 git_repo_url 必须对应届次内启用的“代码仓库”URL 材料快照。
--   4. 快照必须属于同一作品版本，类型和顺序一致，且 URL 内容（去首尾空白后按二进制）完全一致。
--   5. 任一历史 URL 缺失对应关系或内容不一致时，以 SQLSTATE 45000 中止 cleanup。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_work_review_legacy_url_integrity//
CREATE PROCEDURE assert_work_review_legacy_url_integrity()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_submission'
       AND column_name = 'demo_video_url'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_submission'
       AND column_name = 'git_repo_url'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'legacy URL integrity check requires pre-cleanup work_submission URL columns';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'work_submission_material'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'edition_work_material'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'legacy URL integrity check requires dynamic material snapshot tables';
  END IF;

  DROP TEMPORARY TABLE IF EXISTS work_review_legacy_url_violations;
  CREATE TEMPORARY TABLE work_review_legacy_url_violations (
    violation_type VARCHAR(64) NOT NULL,
    submission_id BIGINT NOT NULL,
    legacy_field VARCHAR(32) NOT NULL
  ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

  INSERT INTO work_review_legacy_url_violations
    (violation_type, submission_id, legacy_field)
  SELECT
    CASE
      WHEN material.id IS NULL THEN 'demo_video_material_missing'
      WHEN snapshot.id IS NULL THEN 'demo_video_snapshot_missing'
      WHEN snapshot.material_type_snapshot <> 'URL'
        OR snapshot.sort_no_snapshot <> 3
        THEN 'demo_video_snapshot_mapping_mismatch'
      ELSE 'demo_video_snapshot_content_mismatch'
    END,
    submission.id,
    'demo_video_url'
  FROM work_submission submission
  LEFT JOIN edition_work_config config
    ON config.edition_id = submission.edition_id
  LEFT JOIN edition_work_material material
    ON material.config_id = config.id
   AND material.sort_no = 3
   AND material.deleted = 0
   AND material.material_mode <> 'DISABLED'
   AND material.material_type = 'URL'
  LEFT JOIN work_submission_material snapshot
    ON snapshot.submission_id = submission.id
   AND snapshot.edition_material_id = material.id
   AND snapshot.deleted = 0
  WHERE NULLIF(TRIM(submission.demo_video_url), '') IS NOT NULL
    AND (
      material.id IS NULL
      OR snapshot.id IS NULL
      OR snapshot.material_type_snapshot <> 'URL'
      OR snapshot.sort_no_snapshot <> 3
      OR BINARY COALESCE(TRIM(snapshot.url_value), '')
         <> BINARY TRIM(submission.demo_video_url)
    );

  INSERT INTO work_review_legacy_url_violations
    (violation_type, submission_id, legacy_field)
  SELECT
    CASE
      WHEN material.id IS NULL THEN 'git_repo_material_missing'
      WHEN snapshot.id IS NULL THEN 'git_repo_snapshot_missing'
      WHEN snapshot.material_type_snapshot <> 'URL'
        OR snapshot.sort_no_snapshot <> 4
        THEN 'git_repo_snapshot_mapping_mismatch'
      ELSE 'git_repo_snapshot_content_mismatch'
    END,
    submission.id,
    'git_repo_url'
  FROM work_submission submission
  LEFT JOIN edition_work_config config
    ON config.edition_id = submission.edition_id
  LEFT JOIN edition_work_material material
    ON material.config_id = config.id
   AND material.sort_no = 4
   AND material.deleted = 0
   AND material.material_mode <> 'DISABLED'
   AND material.material_type = 'URL'
  LEFT JOIN work_submission_material snapshot
    ON snapshot.submission_id = submission.id
   AND snapshot.edition_material_id = material.id
   AND snapshot.deleted = 0
  WHERE NULLIF(TRIM(submission.git_repo_url), '') IS NOT NULL
    AND (
      material.id IS NULL
      OR snapshot.id IS NULL
      OR snapshot.material_type_snapshot <> 'URL'
      OR snapshot.sort_no_snapshot <> 4
      OR BINARY COALESCE(TRIM(snapshot.url_value), '')
         <> BINARY TRIM(submission.git_repo_url)
    );

  IF EXISTS (
    SELECT 1 FROM work_review_legacy_url_violations LIMIT 1
  ) THEN
    SELECT violation_type, submission_id, legacy_field
      FROM work_review_legacy_url_violations
     ORDER BY submission_id, legacy_field
     LIMIT 50;
    DROP TEMPORARY TABLE work_review_legacy_url_violations;
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'legacy work submission URLs are not completely migrated; cleanup aborted';
  END IF;

  DROP TEMPORARY TABLE work_review_legacy_url_violations;
END//
DELIMITER ;

CALL assert_work_review_legacy_url_integrity();
DROP PROCEDURE assert_work_review_legacy_url_integrity;

SELECT 'work_review_scoring_legacy_url_integrity_passed' AS url_integrity_result;
