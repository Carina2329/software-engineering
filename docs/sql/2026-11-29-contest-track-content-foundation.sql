-- 比赛赛道、内容模式与固定赛题兼容新增（MySQL 8.0）
-- 版本：1.1.0（2026-11-29）
-- 前置：2026-11-08-contest-db-base.sql、2026-11-24-team-registration-foundation.sql、
--      2026-11-28-contest-category-foundation.sql
-- 注意：DDL 在 MySQL 中会隐式提交，执行前必须备份数据库。
-- 本脚本只做兼容新增、默认赛道初始化、旧赛题安全映射，不删除任何旧业务数据。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_contest_track_content_foundation//
CREATE PROCEDURE assert_contest_track_content_foundation()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'contest_edition'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'contest_edition is missing; initialize the base schema first';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'contest_topic'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'contest_topic is missing; initialize the base schema first';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'team_registration'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'team_registration is missing; apply team registration foundation first';
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'contest_track'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'contest_track already exists; foundation appears to be already applied';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM contest_edition
     WHERE deleted = 0
       AND topic_mode IS NOT NULL
       AND topic_mode NOT IN (
         'PRESET_UNLIMITED', 'PRESET_LIMITED', 'SELF_PROPOSED', 'NO_TOPIC'
       )
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'contest_edition.topic_mode contains an unsupported legacy value; map it manually before migration';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM contest_topic legacy_topic
      LEFT JOIN contest_edition edition
        ON edition.id = legacy_topic.edition_id
       AND edition.deleted = 0
     WHERE edition.id IS NULL
        OR legacy_topic.topic_name IS NULL
        OR TRIM(legacy_topic.topic_name) = ''
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'legacy contest_topic cannot be mapped to an active edition default track; export and repair it manually';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM contest_topic legacy_topic
      JOIN contest_edition edition
        ON edition.id = legacy_topic.edition_id
       AND edition.deleted = 0
     WHERE legacy_topic.deleted = 0
       AND (
         edition.topic_mode IS NULL
         OR edition.topic_mode NOT IN ('PRESET_UNLIMITED', 'PRESET_LIMITED')
       )
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'active legacy fixed topics exist under a non-preset edition mode; archive or handle them manually before migration';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM contest_topic
     WHERE max_teams IS NOT NULL
        OR chosen_count <> 0
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'legacy fixed-topic quota or chosen_count exists; map the quota manually and reset it before migration';
  END IF;

  IF EXISTS (
    SELECT 1 FROM team WHERE topic_id IS NOT NULL LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'team.topic_id contains non-null legacy selections; export and map them manually before migration';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'team_topic_application'
  ) THEN
    SET @legacy_topic_application_count = 0;
    SET @legacy_topic_application_sql =
      'SELECT COUNT(*) INTO @legacy_topic_application_count FROM team_topic_application';
    PREPARE legacy_topic_application_stmt FROM @legacy_topic_application_sql;
    EXECUTE legacy_topic_application_stmt;
    DEALLOCATE PREPARE legacy_topic_application_stmt;
    IF @legacy_topic_application_count > 0 THEN
      SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'team_topic_application contains legacy independent-topic review rows; export and handle them manually before migration';
    END IF;
  END IF;
END//
DELIMITER ;

CALL assert_contest_track_content_foundation();
DROP PROCEDURE assert_contest_track_content_foundation;

CREATE TABLE contest_track (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  edition_id BIGINT NOT NULL COMMENT '所属届次 contest_edition.id',
  track_name VARCHAR(128) NOT NULL COMMENT '赛道名称',
  track_description VARCHAR(500) DEFAULT NULL COMMENT '赛道说明',
  topic_mode VARCHAR(24) NOT NULL COMMENT '内容模式：NO_TOPIC/SINGLE_TOPIC/PRESET_TOPICS/SELF_PROPOSED',
  single_topic_title VARCHAR(128) DEFAULT NULL COMMENT 'SINGLE_TOPIC 统一主题标题',
  single_topic_description VARCHAR(512) DEFAULT NULL COMMENT 'SINGLE_TOPIC 统一主题说明',
  max_teams INT DEFAULT NULL COMMENT '赛道队伍名额；NULL 表示不限量',
  occupied_count INT NOT NULL DEFAULT 0 COMMENT '当前占用队伍数',
  status TINYINT NOT NULL DEFAULT 1 COMMENT '启用状态：0=停用，1=启用',
  is_default TINYINT NOT NULL DEFAULT 0 COMMENT '是否隐藏默认赛道：0=否，1=是',
  visible TINYINT NOT NULL DEFAULT 1 COMMENT '是否对学生可见：0=否，1=是',
  sort_order SMALLINT NOT NULL DEFAULT 0 COMMENT '展示排序',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by BIGINT NOT NULL,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  updated_by BIGINT DEFAULT NULL,
  deleted TINYINT NOT NULL DEFAULT 0,
  deleted_at DATETIME DEFAULT NULL,
  version INT NOT NULL DEFAULT 0,
  active_default_edition_id BIGINT
    GENERATED ALWAYS AS (
      CASE WHEN deleted = 0 AND is_default = 1 THEN edition_id ELSE NULL END
    ) STORED,
  active_visible_track_name VARCHAR(128)
    GENERATED ALWAYS AS (
      CASE WHEN deleted = 0 AND status = 1 AND visible = 1 THEN track_name ELSE NULL END
    ) STORED,
  UNIQUE KEY uk_track_default_edition (active_default_edition_id),
  UNIQUE KEY uk_track_visible_name (edition_id, active_visible_track_name),
  KEY idx_track_edition_status (edition_id, status, visible),
  CONSTRAINT chk_track_topic_mode CHECK (
    topic_mode IN ('NO_TOPIC', 'SINGLE_TOPIC', 'PRESET_TOPICS', 'SELF_PROPOSED')
  ),
  CONSTRAINT chk_track_max_teams CHECK (max_teams IS NULL OR max_teams > 0),
  CONSTRAINT chk_track_occupied CHECK (occupied_count >= 0),
  CONSTRAINT chk_track_capacity CHECK (
    max_teams IS NULL OR occupied_count <= max_teams
  ),
  CONSTRAINT chk_track_status CHECK (status IN (0, 1)),
  CONSTRAINT chk_track_default CHECK (is_default IN (0, 1)),
  CONSTRAINT chk_track_visible CHECK (visible IN (0, 1)),
  CONSTRAINT chk_track_default_state CHECK (
    is_default = 0 OR (visible = 0 AND status = 1)
  ),
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
  COMMENT='届次下的赛道、内容模式和赛道名额';

ALTER TABLE contest_topic
  MODIFY COLUMN edition_id BIGINT NULL
    COMMENT '旧字段：迁移后保留原届次，仅兼容保留',
  ADD COLUMN track_id BIGINT DEFAULT NULL
    COMMENT '所属赛道 contest_track.id' AFTER edition_id,
  ADD COLUMN topic_code VARCHAR(32) DEFAULT NULL
    COMMENT '赛道内稳定赛题编码' AFTER topic_name,
  ADD COLUMN topic_description VARCHAR(512) DEFAULT NULL
    COMMENT '赛题说明' AFTER topic_code,
  ADD COLUMN status TINYINT NOT NULL DEFAULT 1
    COMMENT '启用状态：0=停用，1=启用' AFTER chosen_count,
  ADD COLUMN sort_order SMALLINT NOT NULL DEFAULT 0
    COMMENT '展示排序' AFTER status;

-- 保留旧届次内容模式，不再把所有默认赛道统一设置为 NO_TOPIC。
INSERT INTO contest_track (
  edition_id, track_name, track_description, topic_mode,
  single_topic_title, single_topic_description,
  max_teams, occupied_count, status, is_default, visible, sort_order,
  created_at, created_by, updated_at, updated_by, deleted, version
)
SELECT edition.id,
       CONCAT(LEFT(edition.edition_name, 123), '-默认赛道'),
       '迁移生成的隐藏默认赛道，仅在无可见赛道时参与报名',
       CASE edition.topic_mode
         WHEN 'PRESET_UNLIMITED' THEN 'PRESET_TOPICS'
         WHEN 'PRESET_LIMITED' THEN 'PRESET_TOPICS'
         WHEN 'SELF_PROPOSED' THEN 'SELF_PROPOSED'
         WHEN 'NO_TOPIC' THEN 'NO_TOPIC'
         ELSE 'NO_TOPIC'
       END,
       NULL, NULL, NULL, 0, 1, 1, 0, 0,
       NOW(), 0, NOW(), 0, 0, 0
  FROM contest_edition edition
 WHERE edition.deleted = 0;

-- 旧赛题的 ID 稳定且唯一，按所属届次默认赛道迁移，已逻辑删除的赛题同样回填。
UPDATE contest_topic legacy_topic
  JOIN contest_track default_track
    ON default_track.edition_id = legacy_topic.edition_id
   AND default_track.deleted = 0
   AND default_track.is_default = 1
   SET legacy_topic.track_id = default_track.id,
       legacy_topic.topic_code = CONCAT('LEGACY-', legacy_topic.id),
       legacy_topic.topic_description =
         NULLIF(TRIM(legacy_topic.tech_requirement), ''),
       legacy_topic.status = CASE WHEN legacy_topic.deleted = 1 THEN 0 ELSE 1 END,
       legacy_topic.sort_order = 0;

DELIMITER //
DROP PROCEDURE IF EXISTS assert_contest_track_topic_backfill_complete//
CREATE PROCEDURE assert_contest_track_topic_backfill_complete()
BEGIN
  IF EXISTS (
    SELECT 1
      FROM contest_topic legacy_topic
      LEFT JOIN contest_track default_track
        ON default_track.id = legacy_topic.track_id
       AND default_track.deleted = 0
       AND default_track.is_default = 1
       AND default_track.edition_id = legacy_topic.edition_id
     WHERE legacy_topic.track_id IS NULL
        OR legacy_topic.topic_code IS NULL
        OR TRIM(legacy_topic.topic_code) = ''
        OR default_track.id IS NULL
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'legacy contest_topic mapping is incomplete; export the table and handle unmapped rows before retrying';
  END IF;
END//
DELIMITER ;

CALL assert_contest_track_topic_backfill_complete();
DROP PROCEDURE assert_contest_track_topic_backfill_complete;

ALTER TABLE contest_topic
  MODIFY COLUMN track_id BIGINT NOT NULL
    COMMENT '所属赛道 contest_track.id',
  MODIFY COLUMN topic_code VARCHAR(32) NOT NULL
    COMMENT '赛道内稳定赛题编码',
  ADD COLUMN active_track_topic_code VARCHAR(32)
    GENERATED ALWAYS AS (
      CASE WHEN deleted = 0 AND status = 1 THEN topic_code ELSE NULL END
    ) STORED,
  ADD UNIQUE KEY uk_topic_track_code (track_id, active_track_topic_code),
  ADD KEY idx_topic_track_status (track_id, status, deleted),
  ADD CONSTRAINT fk_topic_track
    FOREIGN KEY (track_id) REFERENCES contest_track (id),
  ADD CONSTRAINT chk_topic_status CHECK (status IN (0, 1)),
  ADD CONSTRAINT chk_topic_code CHECK (TRIM(topic_code) <> '');

ALTER TABLE team_registration
  ADD COLUMN track_id BIGINT DEFAULT NULL
    COMMENT '本轮报名赛道 contest_track.id' AFTER quota_school_id,
  ADD COLUMN track_name_snapshot VARCHAR(128) DEFAULT NULL
    COMMENT '本轮赛道名称快照' AFTER track_id,
  ADD COLUMN track_quota_limited_snapshot TINYINT DEFAULT NULL
    COMMENT '本轮赛道是否限量快照：0=不限量，1=限量' AFTER track_name_snapshot,
  ADD COLUMN track_max_teams_snapshot INT DEFAULT NULL
    COMMENT '本轮赛道名额上限快照；NULL 表示不限量' AFTER track_quota_limited_snapshot,
  ADD COLUMN track_quota_held TINYINT NOT NULL DEFAULT 0
    COMMENT '本轮是否实际占用赛道名额：0/1' AFTER track_max_teams_snapshot,
  ADD CONSTRAINT chk_registration_track_quota_held
    CHECK (track_quota_held IN (0, 1)),
  ADD CONSTRAINT chk_registration_track_quota_limit
    CHECK (track_quota_limited_snapshot IS NULL
      OR track_quota_limited_snapshot IN (0, 1)),
  ADD KEY idx_registration_edition_track (edition_id, track_id);

SELECT 'contest_track_content_foundation_applied' AS foundation_result;
