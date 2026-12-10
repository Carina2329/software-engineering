-- 作品动态材料与评分配置基础结构（MySQL 8.0）
-- 版本：1.0.0（2026-12-10）
-- 前置：
--   1. 已执行 2026-12-06-work-submission-foundation.sql
--   2. 已执行 2026-12-09-work-review-scoring-preflight.sql 并安全通过
-- 用途：
--   新增 edition_work_config、edition_work_material、work_submission_material，
--   并为 work_file 增加 submission_material_id 动态材料映射。
-- 安全规则：
--   DDL 会隐式提交。发现重复执行或结构冲突时保持可重复执行的幂等语义，
--   不清理、不覆盖任何现有业务数据。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_work_review_foundation_preconditions//
CREATE PROCEDURE assert_work_review_foundation_preconditions()
BEGIN
  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'work_submission'
  ) OR NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
  ) OR NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'edition_work_policy'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work review scoring foundation requires work_submission, work_file and edition_work_policy';
  END IF;

  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'created_by'
  ) OR NOT EXISTS (
    SELECT 1
      FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'version'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work_file is missing the work-submission foundation columns';
  END IF;
END//
DELIMITER ;

CALL assert_work_review_foundation_preconditions();
DROP PROCEDURE assert_work_review_foundation_preconditions;

CREATE TABLE IF NOT EXISTS edition_work_config (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  edition_id BIGINT NOT NULL COMMENT '届次',
  material_version INT NOT NULL DEFAULT 0 COMMENT '材料配置版本',
  material_frozen_at DATETIME DEFAULT NULL COMMENT '首次作品草稿冻结时间',
  rubric_version INT NOT NULL DEFAULT 0 COMMENT '评分维度配置版本',
  rubric_frozen_at DATETIME DEFAULT NULL COMMENT '首次评审分配冻结时间',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by BIGINT NOT NULL,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  updated_by BIGINT DEFAULT NULL,
  UNIQUE KEY uk_edition_work_config_edition (edition_id),
  CONSTRAINT chk_edition_work_material_version CHECK (material_version >= 0),
  CONSTRAINT chk_edition_work_rubric_version CHECK (rubric_version >= 0),
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
  COMMENT='届次动态材料与评分维度配置版本';

CREATE TABLE IF NOT EXISTS edition_work_material (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  config_id BIGINT NOT NULL COMMENT 'edition_work_config 主键',
  material_name VARCHAR(100) NOT NULL COMMENT '材料名称',
  material_type VARCHAR(8) NOT NULL COMMENT 'FILE / URL',
  material_mode VARCHAR(16) NOT NULL COMMENT 'DISABLED / OPTIONAL / REQUIRED',
  visibility VARCHAR(16) NOT NULL COMMENT 'BLIND_REVIEW / ADMIN_ONLY',
  sort_no TINYINT NOT NULL COMMENT '材料顺序',
  allowed_extensions VARCHAR(128) DEFAULT NULL COMMENT 'FILE 材料允许扩展名',
  max_file_size_bytes BIGINT DEFAULT NULL COMMENT 'FILE 单文件上限',
  max_length INT DEFAULT NULL COMMENT 'URL 内容上限',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by BIGINT NOT NULL,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  updated_by BIGINT DEFAULT NULL,
  deleted TINYINT NOT NULL DEFAULT 0,
  deleted_at DATETIME DEFAULT NULL,
  version INT NOT NULL DEFAULT 0,
  active_name VARCHAR(100)
    GENERATED ALWAYS AS (
      CASE WHEN deleted = 0 THEN material_name ELSE NULL END
    ) STORED,
  UNIQUE KEY uk_edition_work_material_active_name (config_id, active_name),
  KEY idx_edition_work_material_config (config_id, deleted, sort_no),
  CONSTRAINT chk_edition_work_material_type CHECK (
    material_type IN ('FILE', 'URL')
  ),
  CONSTRAINT chk_edition_work_material_mode CHECK (
    material_mode IN ('DISABLED', 'OPTIONAL', 'REQUIRED')
  ),
  CONSTRAINT chk_edition_work_material_visibility CHECK (
    visibility IN ('BLIND_REVIEW', 'ADMIN_ONLY')
  ),
  CONSTRAINT chk_edition_work_material_sort CHECK (sort_no BETWEEN 1 AND 20),
  CONSTRAINT chk_edition_work_material_file_size CHECK (
    max_file_size_bytes IS NULL
    OR max_file_size_bytes BETWEEN 1 AND 5368709120
  ),
  CONSTRAINT chk_edition_work_material_url_length CHECK (
    max_length IS NULL OR max_length BETWEEN 1 AND 1000
  ),
  CONSTRAINT chk_edition_work_material_shape CHECK (
    (
      material_type = 'FILE'
      AND max_length IS NULL
    ) OR (
      material_type = 'URL'
      AND allowed_extensions IS NULL
      AND max_file_size_bytes IS NULL
    )
  ),
  CONSTRAINT chk_edition_work_material_deleted CHECK (
    (deleted = 0 AND deleted_at IS NULL)
    OR (deleted = 1)
  ),
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
  COMMENT='届次动态作品材料定义';

CREATE TABLE IF NOT EXISTS work_submission_material (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  submission_id BIGINT NOT NULL COMMENT '作品提交版本',
  edition_material_id BIGINT NOT NULL COMMENT '来源 edition_work_material',
  material_name_snapshot VARCHAR(100) NOT NULL COMMENT '材料名称快照',
  material_type_snapshot VARCHAR(8) NOT NULL COMMENT 'FILE / URL',
  material_mode_snapshot VARCHAR(16) NOT NULL COMMENT '冻结时材料模式',
  visibility_snapshot VARCHAR(16) NOT NULL COMMENT '冻结时可见范围',
  sort_no_snapshot TINYINT NOT NULL COMMENT '冻结时顺序',
  url_value VARCHAR(1000) DEFAULT NULL COMMENT 'URL 材料内容；草稿允许为空',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by BIGINT NOT NULL,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  updated_by BIGINT DEFAULT NULL,
  deleted TINYINT NOT NULL DEFAULT 0,
  deleted_at DATETIME DEFAULT NULL,
  version INT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_work_submission_material (submission_id, edition_material_id),
  KEY idx_work_submission_material_submission (submission_id, deleted, sort_no_snapshot),
  CONSTRAINT chk_work_submission_material_type CHECK (
    material_type_snapshot IN ('FILE', 'URL')
  ),
  CONSTRAINT chk_work_submission_material_mode CHECK (
    material_mode_snapshot IN ('DISABLED', 'OPTIONAL', 'REQUIRED')
  ),
  CONSTRAINT chk_work_submission_material_visibility CHECK (
    visibility_snapshot IN ('BLIND_REVIEW', 'ADMIN_ONLY')
  ),
  CONSTRAINT chk_work_submission_material_sort CHECK (
    sort_no_snapshot BETWEEN 1 AND 20
  ),
  CONSTRAINT chk_work_submission_material_shape CHECK (
    (
      material_type_snapshot = 'FILE'
      AND url_value IS NULL
    ) OR material_type_snapshot = 'URL'
  ),
  CONSTRAINT chk_work_submission_material_deleted CHECK (
    (deleted = 0 AND deleted_at IS NULL)
    OR (deleted = 1)
  ),
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
  COMMENT='作品提交的届次材料快照';

DELIMITER //
DROP PROCEDURE IF EXISTS alter_work_file_for_dynamic_material//
CREATE PROCEDURE alter_work_file_for_dynamic_material()
BEGIN
  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND column_name = 'submission_material_id'
  ) THEN
    ALTER TABLE work_file
      ADD COLUMN submission_material_id BIGINT DEFAULT NULL
        COMMENT '动态材料快照；阶段 2 新写入必须非空'
        AFTER file_id;
  END IF;

  IF EXISTS (
    SELECT 1
      FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND index_name = 'uk_work_file_type'
  ) THEN
    ALTER TABLE work_file DROP INDEX uk_work_file_type;
  END IF;

  ALTER TABLE work_file
    MODIFY COLUMN submission_id BIGINT DEFAULT NULL
      COMMENT '旧固定模型映射；动态模型新写入不使用',
    MODIFY COLUMN file_type TINYINT DEFAULT NULL
      COMMENT '旧固定模型用途；动态模型新写入不使用';

  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
       AND index_name = 'idx_work_file_submission_material'
  ) THEN
    ALTER TABLE work_file
      ADD KEY idx_work_file_submission_material (submission_material_id);
  END IF;
END//
DELIMITER ;

CALL alter_work_file_for_dynamic_material();
DROP PROCEDURE alter_work_file_for_dynamic_material;

SELECT 'work_review_scoring_foundation_applied' AS foundation_result;
