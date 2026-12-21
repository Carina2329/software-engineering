-- 作品动态材料配置与历史数据回填（MySQL 8.0）
-- 版本：1.0.0（2026-12-10）
-- 前置：2026-12-10-work-review-scoring-foundation.sql 已成功执行。
-- 规则：
--   1. 每个届次生成一条 edition_work_config。
--   2. 旧四类材料转换为动态材料定义，旧材料默认 BLIND_REVIEW。
--   3. 每个历史作品只为未关闭材料生成快照；URL 草稿允许为空。
--   4. work_file.file_type=1/2 回填到对应 submission_material_id。
--   5. 脚本可重复执行，不重复生成配置、定义、快照或文件映射。
--   6. 本脚本只能在阶段 7 cleanup 之前运行；cleanup 删除旧列和旧表后不得再执行。
--
-- 【大白话理解】这是旧材料体系的“搬家车”：foundation 已经盖好动态表，本脚本把历史数据搬进去。
-- 先跑前置检查，随后按顺序：给每个旧届次补一条 edition_work_config → 把旧版固定四类材料
-- 转成 edition_work_material 模板 → 给每个历史作品复制当时材料的 work_submission_material 快照
-- → 根据 work_file 旧 file_type 找到刚生成的对应快照 ID 回填 submission_material_id。
-- 每一步都用 NOT EXISTS / LEFT JOIN ... IS NULL 只补缺口，重复执行不会翻倍；最后检查是否还有
-- 该映射而未映射的文件，并补唯一索引。旧列先不删，便于校验和阶段 1 回滚。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_work_review_backfill_preconditions//
CREATE PROCEDURE assert_work_review_backfill_preconditions()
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
        'work review scoring foundation tables are missing; run the foundation script first';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'submission_material_id'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work_file.submission_material_id is missing; run the foundation script first';
  END IF;
END//
DELIMITER ;

CALL assert_work_review_backfill_preconditions();
DROP PROCEDURE assert_work_review_backfill_preconditions;

-- 第 1 步：旧届次没有动态配置主行时补一条版本 0 的主行，已有则不动。
INSERT INTO edition_work_config
  (edition_id, material_version, material_frozen_at, rubric_version,
   rubric_frozen_at, created_at, created_by, updated_at, updated_by)
SELECT
  e.id,
  1,
  (
    SELECT MIN(ws.created_at)
      FROM work_submission ws
     WHERE ws.edition_id = e.id
  ),
  0,
  NULL,
  NOW(),
  COALESCE(p.created_by, e.created_by, 0),
  NOW(),
  COALESCE(p.updated_by, p.created_by, e.updated_by, e.created_by, 0)
FROM contest_edition e
LEFT JOIN edition_work_policy p ON p.edition_id = e.id
ON DUPLICATE KEY UPDATE edition_id = VALUES(edition_id);

-- 第 2 步：把旧固定材料列/策略转成统一的动态材料定义；旧材料默认盲评可见，关闭项不生成启用定义。
INSERT INTO edition_work_material
  (config_id, material_name, material_type, material_mode, visibility,
   sort_no, allowed_extensions, max_file_size_bytes, max_length,
   created_at, created_by, updated_at, updated_by, deleted, deleted_at, version)
SELECT *
FROM (
  SELECT
    c.id AS config_id,
    legacy.material_name,
    legacy.material_type,
    CASE legacy.sort_no
      WHEN 1 THEN p.main_material_mode
      WHEN 2 THEN p.code_archive_mode
      WHEN 3 THEN p.demo_video_mode
      WHEN 4 THEN p.git_repo_mode
    END AS material_mode,
    'BLIND_REVIEW' AS visibility,
    legacy.sort_no,
    CASE legacy.sort_no
      WHEN 1 THEN p.main_material_extensions
      WHEN 2 THEN p.code_archive_extensions
      ELSE NULL
    END AS allowed_extensions,
    CASE legacy.sort_no
      WHEN 1 THEN p.main_material_max_mb * 1048576
      WHEN 2 THEN p.code_archive_max_mb * 1048576
      ELSE NULL
    END AS max_file_size_bytes,
    CASE legacy.sort_no
      WHEN 3 THEN p.demo_video_max_length
      WHEN 4 THEN p.git_repo_max_length
      ELSE NULL
    END AS max_length,
    NOW() AS created_at,
    COALESCE(p.created_by, c.created_by, 0) AS created_by,
    NOW() AS updated_at,
    COALESCE(p.updated_by, p.created_by, c.updated_by, c.created_by, 0) AS updated_by,
    0 AS deleted,
    NULL AS deleted_at,
    0 AS version
  FROM edition_work_config c
  JOIN edition_work_policy p ON p.edition_id = c.edition_id
  JOIN (
    SELECT 1 AS sort_no, '作品主文件' AS material_name, 'FILE' AS material_type
    UNION ALL SELECT 2, '代码包', 'FILE'
    UNION ALL SELECT 3, '演示视频', 'URL'
    UNION ALL SELECT 4, '代码仓库', 'URL'
  ) legacy
) migrated_materials
ON DUPLICATE KEY UPDATE config_id = edition_work_material.config_id;

-- 第 3 步：为历史作品复制材料快照。快照是“当时有什么材料”的证据，不能依赖以后会变的模板。
INSERT INTO work_submission_material
  (submission_id, edition_material_id, material_name_snapshot,
   material_type_snapshot, material_mode_snapshot, visibility_snapshot,
   sort_no_snapshot, url_value, created_at, created_by,
   updated_at, updated_by, deleted, deleted_at, version)
SELECT
  ws.id,
  material.id,
  material.material_name,
  material.material_type,
  material.material_mode,
  material.visibility,
  material.sort_no,
  CASE material.sort_no
    WHEN 3 THEN NULLIF(TRIM(ws.demo_video_url), '')
    WHEN 4 THEN NULLIF(TRIM(ws.git_repo_url), '')
    ELSE NULL
  END,
  ws.created_at,
  0,
  ws.created_at,
  0,
  0,
  NULL,
  0
FROM work_submission ws
JOIN edition_work_config config ON config.edition_id = ws.edition_id
JOIN edition_work_material material
  ON material.config_id = config.id
 AND material.deleted = 0
 AND material.material_mode <> 'DISABLED'
LEFT JOIN work_submission_material existing
  ON existing.submission_id = ws.id
 AND existing.edition_material_id = material.id
WHERE existing.id IS NULL;

-- 第 4 步：按旧 work_file.file_type 找到同作品对应材料的快照，把新外键 submission_material_id 补上。
UPDATE work_file wf
JOIN work_submission ws ON ws.id = wf.submission_id
JOIN edition_work_config config ON config.edition_id = ws.edition_id
JOIN edition_work_material material
  ON material.config_id = config.id
 AND material.sort_no = 1
 AND material.deleted = 0
JOIN work_submission_material snapshot
  ON snapshot.submission_id = ws.id
 AND snapshot.edition_material_id = material.id
SET wf.submission_material_id = snapshot.id
WHERE wf.file_type = 1
  AND wf.submission_material_id IS NULL;

UPDATE work_file wf
JOIN work_submission ws ON ws.id = wf.submission_id
JOIN edition_work_config config ON config.edition_id = ws.edition_id
JOIN edition_work_material material
  ON material.config_id = config.id
 AND material.sort_no = 2
 AND material.deleted = 0
JOIN work_submission_material snapshot
  ON snapshot.submission_id = ws.id
 AND snapshot.edition_material_id = material.id
SET wf.submission_material_id = snapshot.id
WHERE wf.file_type = 2
  AND wf.submission_material_id IS NULL;

DELIMITER //
-- 第 5 步：搬完后验收。仍有无法映射的旧文件就中止；全部通过才补动态关联的唯一索引。
DROP PROCEDURE IF EXISTS validate_and_finalize_work_review_backfill//
CREATE PROCEDURE validate_and_finalize_work_review_backfill()
BEGIN
  IF EXISTS (
    SELECT 1
      FROM work_file
     WHERE submission_material_id IS NULL
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work_file contains a row that cannot be mapped to a dynamic material snapshot';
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
        'work_file submission does not match its dynamic material snapshot';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM (
        SELECT config_id, COUNT(*) AS material_count
          FROM edition_work_material
         WHERE deleted = 0
         GROUP BY config_id
        HAVING COUNT(*) > 20
      ) invalid_material_count
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'an edition contains more than 20 active dynamic work materials';
  END IF;

  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND index_name = 'uk_work_file_material_file'
  ) THEN
    ALTER TABLE work_file
      ADD UNIQUE KEY uk_work_file_material_file
        (submission_material_id, file_id);
  END IF;
END//
DELIMITER ;

CALL validate_and_finalize_work_review_backfill();
DROP PROCEDURE validate_and_finalize_work_review_backfill;

SELECT
  (SELECT COUNT(*) FROM edition_work_config) AS edition_configs,
  (SELECT COUNT(*) FROM edition_work_material WHERE deleted = 0) AS active_materials,
  (SELECT COUNT(*) FROM work_submission_material WHERE deleted = 0) AS submission_materials,
  (SELECT COUNT(*) FROM work_file WHERE submission_material_id IS NOT NULL) AS mapped_work_files;

SELECT 'work_review_scoring_backfill_completed' AS backfill_result;
