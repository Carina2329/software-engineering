-- 比赛赛道、内容模式与固定赛题旧模型清理（MySQL 8.0）
-- 版本：1.1.0（2026-11-29，草案；第 3 天确认后执行）
-- 前置：2026-11-29-contest-track-content-foundation.sql 和回填脚本已成功执行。
-- 用途：删除当前代码不再使用的旧选题权限与旧字段。
-- 安全规则：先验证旧数据已完整映射到新内容模型；无法映射的旧业务数据仍存在时中止，绝不自动删除。
-- 执行前必须备份数据库；DDL 会隐式提交。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

-- 1. 先完成只读安全检查；任一危险数据存在时，权限和业务结构均保持不变。
DELIMITER //
DROP PROCEDURE IF EXISTS assert_contest_track_cleanup_safe//
CREATE PROCEDURE assert_contest_track_cleanup_safe()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'contest_track'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'contest_track is missing; run foundation before cleanup';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM contest_topic legacy_topic
      LEFT JOIN contest_track track
        ON track.id = legacy_topic.track_id
       AND track.deleted = 0
     WHERE legacy_topic.track_id IS NULL
        OR track.id IS NULL
        OR (
          legacy_topic.edition_id IS NOT NULL
          AND track.edition_id <> legacy_topic.edition_id
        )
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'contest_topic is not fully mapped to valid tracks; repair the new model before dropping legacy columns';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM contest_topic topic
      JOIN contest_track track ON track.id = topic.track_id
     WHERE topic.deleted = 0
       AND topic.status = 1
       AND track.topic_mode <> 'PRESET_TOPICS'
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'enabled fixed topics exist on a non-PRESET_TOPICS track; archive them before cleanup';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM contest_edition edition
      LEFT JOIN contest_track default_track
        ON default_track.edition_id = edition.id
       AND default_track.deleted = 0
       AND default_track.is_default = 1
     WHERE edition.deleted = 0
       AND edition.topic_mode IS NOT NULL
       AND (
         default_track.id IS NULL
         OR default_track.topic_mode <> CASE edition.topic_mode
           WHEN 'PRESET_UNLIMITED' THEN 'PRESET_TOPICS'
           WHEN 'PRESET_LIMITED' THEN 'PRESET_TOPICS'
           WHEN 'SELF_PROPOSED' THEN 'SELF_PROPOSED'
           WHEN 'NO_TOPIC' THEN 'NO_TOPIC'
           ELSE ''
         END
       )
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'legacy edition topic mode does not match its default track; repair the new content model before cleanup';
  END IF;

  IF EXISTS (
    SELECT 1 FROM team WHERE topic_id IS NOT NULL LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'team.topic_id still contains values; export and map them manually before dropping the column';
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
        SET MESSAGE_TEXT = 'team_topic_application still contains independent-topic review rows; export and handle them manually before cleanup';
    END IF;
  END IF;

END//
DELIMITER ;

CALL assert_contest_track_cleanup_safe();
DROP PROCEDURE assert_contest_track_cleanup_safe;

-- 2. 删除旧选题权限点及其角色授权（当前公共种子没有这些记录，仅清理历史测试库）
DELETE rm
  FROM sys_role_menu rm
  JOIN sys_menu m ON m.id = rm.menu_id
 WHERE m.perms IN (
   'team:topic:select', 'team:topic:review', 'team:topic:view',
   'topic:create', 'topic:update'
 );

DELETE FROM sys_menu
 WHERE perms IN (
   'team:topic:select', 'team:topic:review', 'team:topic:view',
   'topic:create', 'topic:update'
 );

-- 3. 第 3 天在新模型验证通过后删除旧字段；迁移后的赛题 edition_id 可直接随列删除。
-- ALTER TABLE contest_topic
--   DROP COLUMN edition_id,
--   DROP COLUMN direction,
--   DROP COLUMN difficulty,
--   DROP COLUMN tech_requirement,
--   DROP COLUMN max_teams,
--   DROP COLUMN chosen_count;

-- ALTER TABLE contest_edition
--   DROP COLUMN topic_mode,
--   DROP COLUMN topic_review_required,
--   DROP COLUMN topic_allocation_mode,
--   DROP COLUMN topic_change_limit;

-- ALTER TABLE team
--   DROP COLUMN topic_id;

SELECT 'contest_track_content_cleanup_draft_checked' AS cleanup_result;
