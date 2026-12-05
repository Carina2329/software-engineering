-- 比赛赛道、内容模式与固定赛题回滚说明（MySQL 8.0）
-- 版本：1.0.0（2026-11-29）
-- 用途：仅用于开发/测试库回退兼容新增结构；生产环境必须先导出新增数据并人工确认。
-- 注意：回滚会丢失 team_registration 的赛道快照和 contest_track/contest_topic 新配置；
--      有任一新增业务数据时脚本会中止，不会静默删除。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_contest_track_content_rollback_safe//
CREATE PROCEDURE assert_contest_track_content_rollback_safe()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'contest_track'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'contest_track does not exist; nothing to roll back';
  END IF;

  IF EXISTS (
    SELECT 1 FROM team_registration
     WHERE deleted = 0 AND track_id IS NOT NULL
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'team_registration already contains track snapshots; export them before rollback';
  END IF;

  IF EXISTS (
    SELECT 1 FROM contest_topic
     WHERE deleted = 0 AND track_id IS NOT NULL
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'contest_topic already contains track-based topics; export them before rollback';
  END IF;

  IF EXISTS (
    SELECT 1 FROM contest_track
     WHERE deleted = 0 AND is_default = 0
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'contest_track contains authored tracks; export them before rollback';
  END IF;
END//
DELIMITER ;

CALL assert_contest_track_content_rollback_safe();
DROP PROCEDURE assert_contest_track_content_rollback_safe;

ALTER TABLE team_registration
  DROP COLUMN track_quota_held,
  DROP COLUMN track_max_teams_snapshot,
  DROP COLUMN track_quota_limited_snapshot,
  DROP COLUMN track_name_snapshot,
  DROP COLUMN track_id;

-- 先把新赛道赛题的届次归属恢复，再删除赛道归属字段；安全断言已保证当前没有赛道数据。
UPDATE contest_topic ct
  JOIN contest_track t ON t.id = ct.track_id
   SET ct.edition_id = t.edition_id
 WHERE ct.edition_id IS NULL;

ALTER TABLE contest_topic
  DROP FOREIGN KEY fk_topic_track,
  DROP INDEX uk_topic_track_code,
  DROP COLUMN active_track_topic_code,
  DROP COLUMN sort_order,
  DROP COLUMN status,
  DROP COLUMN topic_description,
  DROP COLUMN topic_code,
  DROP COLUMN track_id;

ALTER TABLE contest_topic
  MODIFY COLUMN edition_id BIGINT NOT NULL COMMENT '所属届次';

DROP TABLE contest_track;

SELECT 'contest_track_content_rollback_completed' AS rollback_result;
