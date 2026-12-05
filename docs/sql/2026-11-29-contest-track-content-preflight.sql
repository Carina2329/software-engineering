-- 比赛赛道、内容模式与固定赛题迁移预检（MySQL 8.0）
-- 版本：1.1.0（2026-11-29）
-- 前置：已执行 2026-11-24-team-registration-foundation.sql 和 2026-11-28-contest-category-foundation.sql
-- 用途：在 2026-11-29-contest-track-content-foundation.sql 之前检查旧结构是否能安全迁移。
-- 规则：本脚本只读检查，不修改任何业务数据；任一不安全条件立即中止（SQLSTATE 45000）。
-- 安全映射：旧赛题按原 ID 生成 LEGACY-{id} 编码并归入对应届次的隐藏默认赛道。
-- 人工处理：导出报错涉及的旧选题、独立选题或名额数据，由业务负责人确认映射或清理后重试。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_contest_track_content_preflight//
CREATE PROCEDURE assert_contest_track_content_preflight()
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
    WHERE table_schema = DATABASE() AND table_name = 'team'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'team is missing; initialize the base schema first';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'team_registration'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'team_registration is missing; apply 2026-11-24-team-registration-foundation.sql first';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'team_registration'
      AND column_name = 'quota_held'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'team_registration.quota_held is missing; team registration foundation is incomplete';
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'contest_track'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'contest_track already exists; the track-content foundation appears to be already applied';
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
      SET MESSAGE_TEXT = 'team.topic_id contains non-null legacy selections; export and map them to tracks/topics manually before migration';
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

CALL assert_contest_track_content_preflight();
DROP PROCEDURE assert_contest_track_content_preflight;

SELECT 'contest_track_content_preflight_passed' AS preflight_result;
