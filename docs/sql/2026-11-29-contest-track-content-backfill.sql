-- 比赛赛道、内容模式与固定赛题报名快照回填（MySQL 8.0）
-- 版本：1.1.0（2026-11-29）
-- 前置：2026-11-29-contest-track-content-foundation.sql 已成功执行。
-- 用途：为迁移前已存在的报名轮次补充隐藏默认赛道快照，避免历史报名缺少赛道信息。
-- 规则：只回填 track_name_snapshot 为空的轮次；不覆盖新轮次，不修改审核状态和名额占用标记。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

-- 1. 防御性补齐隐藏默认赛道：覆盖基础脚本执行后才创建、尚未经过新代码的届次。
INSERT INTO contest_track (
  edition_id, track_name, track_description, topic_mode,
  single_topic_title, single_topic_description,
  max_teams, occupied_count, status, is_default, visible, sort_order,
  created_at, created_by, updated_at, updated_by, deleted, version
)
SELECT ce.id,
       CONCAT(LEFT(ce.edition_name, 123), '-默认赛道'),
       '迁移生成的隐藏默认赛道，仅在无可见赛道时参与报名',
       CASE ce.topic_mode
         WHEN 'PRESET_UNLIMITED' THEN 'PRESET_TOPICS'
         WHEN 'PRESET_LIMITED' THEN 'PRESET_TOPICS'
         WHEN 'SELF_PROPOSED' THEN 'SELF_PROPOSED'
         WHEN 'NO_TOPIC' THEN 'NO_TOPIC'
         ELSE 'NO_TOPIC'
       END,
       NULL, NULL, NULL, 0, 1, 1, 0, 0,
       NOW(), 0, NOW(), 0, 0, 0
  FROM contest_edition ce
 WHERE ce.deleted = 0
   AND NOT EXISTS (
     SELECT 1 FROM contest_track ct
      WHERE ct.edition_id = ce.id AND ct.deleted = 0 AND ct.is_default = 1
   );

-- 2. 回填历史报名轮次的赛道快照
UPDATE team_registration tr
  JOIN team t
    ON t.id = tr.team_id
   AND t.deleted = 0
  JOIN contest_track ct
    ON ct.edition_id = t.edition_id
   AND ct.is_default = 1
   AND ct.deleted = 0
   SET tr.track_id = ct.id,
       tr.track_name_snapshot = ct.track_name,
       tr.track_quota_limited_snapshot =
         CASE WHEN ct.max_teams IS NULL THEN 0 ELSE 1 END,
       tr.track_max_teams_snapshot = ct.max_teams,
       tr.track_quota_held = 0
 WHERE tr.deleted = 0
   AND tr.track_name_snapshot IS NULL;

DELIMITER //
DROP PROCEDURE IF EXISTS assert_contest_track_backfill_complete//
CREATE PROCEDURE assert_contest_track_backfill_complete()
BEGIN
  IF EXISTS (
    SELECT 1
      FROM team_registration tr
      JOIN team t ON t.id = tr.team_id AND t.deleted = 0
     WHERE tr.deleted = 0
       AND tr.track_name_snapshot IS NULL
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'some team_registration rows could not be backfilled; check missing hidden default track or deleted team';
  END IF;
END//
DELIMITER ;

CALL assert_contest_track_backfill_complete();
DROP PROCEDURE assert_contest_track_backfill_complete;

SELECT COUNT(*) AS registrations_with_track
  FROM team_registration
 WHERE deleted = 0
   AND track_name_snapshot IS NOT NULL;

SELECT 'contest_track_content_backfill_completed' AS backfill_result;
