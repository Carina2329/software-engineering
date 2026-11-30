-- 比赛赛道、内容模式与固定赛题迁移预检（MySQL 8.0）
-- 版本：1.0.0（2026-11-29）
-- 前置：已执行 2026-11-24-team-registration-foundation.sql 和 2026-11-28-contest-category-foundation.sql
-- 用途：在 2026-11-29-contest-track-content-foundation.sql 之前检查旧结构是否能安全迁移。
-- 规则：本脚本只读检查，不修改任何业务数据；任一不安全条件立即中止（SQLSTATE 45000）。
-- 人工处理：先导出并核对旧数据，确认旧选题、旧赛题目名额和 team.topic_id 的去向后，
--          由业务负责人清理或给出映射关系，再重新执行本预检。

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
    SELECT 1 FROM contest_topic WHERE deleted = 0 LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'legacy contest_topic rows exist; export them and define their track mapping manually before migration';
  END IF;

  IF EXISTS (
    SELECT 1 FROM contest_topic WHERE max_teams IS NOT NULL LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'legacy contest_topic.max_teams quota exists; manually confirm that fixed-topic team quota is out of scope before migration';
  END IF;

  IF EXISTS (
    SELECT 1 FROM team WHERE topic_id IS NOT NULL LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'team.topic_id contains non-null legacy selections; export and map them to tracks/topics manually before migration';
  END IF;
END//
DELIMITER ;

CALL assert_contest_track_content_preflight();
DROP PROCEDURE assert_contest_track_content_preflight;

SELECT 'contest_track_content_preflight_passed' AS preflight_result;
