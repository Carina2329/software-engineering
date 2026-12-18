-- 评分维度与评审任务阶段 3 回滚（MySQL 8.0）
-- 适用时机：阶段 3 结构已应用，且尚未产生正式评审任务与评分数据。
-- 安全规则：
--   1. review_assignment 或 review_score 有任一业务行时立即中止。
--   2. 同名维度无法恢复旧唯一键时立即中止。
--   3. 权限清理和 DDL 按存在性判断，可在部分执行后安全重试。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_review_stage3_rollback_safe//
CREATE PROCEDURE assert_review_stage3_rollback_safe()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'review_assignment'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'review_rubric'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'review tables are missing; stage 3 rollback is not applicable';
  END IF;

  IF EXISTS (SELECT 1 FROM review_assignment LIMIT 1)
      OR EXISTS (SELECT 1 FROM review_score LIMIT 1) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'review business rows exist; stage 3 rollback aborted';
  END IF;

  IF EXISTS (
    SELECT 1 FROM review_rubric
     GROUP BY edition_id, dimension_name
    HAVING COUNT(*) > 1
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'soft-deleted duplicate rubric names exist; restore the old unique key manually before rollback';
  END IF;
END//
DELIMITER ;

CALL assert_review_stage3_rollback_safe();
DROP PROCEDURE assert_review_stage3_rollback_safe;

DELETE srm
FROM sys_role_menu srm
JOIN sys_menu m ON m.id = srm.menu_id
WHERE m.perms LIKE 'review:%';

DELETE srm
FROM sys_role_menu srm
JOIN sys_role r ON r.id = srm.role_id
JOIN sys_menu m ON m.id = srm.menu_id
WHERE r.role_code = 'REVIEWER'
  AND m.perms = 'file:download';

DELETE FROM sys_menu
WHERE perms LIKE 'review:%';

DELETE FROM sys_menu
WHERE menu_name = '评审管理'
  AND path = '/admin/reviews';

DELIMITER //
DROP PROCEDURE IF EXISTS restore_review_stage3_assignment//
CREATE PROCEDURE restore_review_stage3_assignment()
BEGIN
  IF EXISTS (
    SELECT 1 FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'review_assignment'
       AND index_name = 'uk_review_assignment_history'
  ) THEN
    ALTER TABLE review_assignment DROP INDEX uk_review_assignment_history;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'review_assignment'
       AND constraint_name = 'chk_review_assignment_status'
  ) THEN
    ALTER TABLE review_assignment DROP CHECK chk_review_assignment_status;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'review_assignment'
       AND column_name = 'cancelled_by'
  ) THEN
    ALTER TABLE review_assignment DROP COLUMN cancelled_by;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'review_assignment'
       AND column_name = 'cancelled_at'
  ) THEN
    ALTER TABLE review_assignment DROP COLUMN cancelled_at;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'review_assignment'
       AND column_name = 'cancel_reason'
  ) THEN
    ALTER TABLE review_assignment DROP COLUMN cancel_reason;
  END IF;
END//
DELIMITER ;

CALL restore_review_stage3_assignment();
DROP PROCEDURE restore_review_stage3_assignment;

DELIMITER //
DROP PROCEDURE IF EXISTS restore_review_stage3_rubric//
CREATE PROCEDURE restore_review_stage3_rubric()
BEGIN
  IF EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'review_rubric'
       AND constraint_name = 'chk_review_rubric_sort'
  ) THEN
    ALTER TABLE review_rubric DROP CHECK chk_review_rubric_sort;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'review_rubric'
       AND constraint_name = 'chk_review_rubric_weight'
  ) THEN
    ALTER TABLE review_rubric DROP CHECK chk_review_rubric_weight;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'review_rubric'
       AND constraint_name = 'chk_review_rubric_range'
  ) THEN
    ALTER TABLE review_rubric DROP CHECK chk_review_rubric_range;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'review_rubric'
       AND index_name = 'uk_review_rubric_active_name'
  ) THEN
    ALTER TABLE review_rubric DROP INDEX uk_review_rubric_active_name;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'review_rubric'
       AND column_name = 'active_name'
  ) THEN
    ALTER TABLE review_rubric DROP COLUMN active_name;
  END IF;

  UPDATE review_rubric
     SET score_range = '0'
   WHERE score_range = '0-100';

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'review_rubric'
       AND index_name = 'uk_rubric_edition_name'
  ) THEN
    ALTER TABLE review_rubric
      ADD UNIQUE KEY uk_rubric_edition_name (edition_id, dimension_name);
  END IF;
END//
DELIMITER ;

CALL restore_review_stage3_rubric();
DROP PROCEDURE restore_review_stage3_rubric;

SELECT 'work_review_stage3_rolled_back' AS rollback_result;
