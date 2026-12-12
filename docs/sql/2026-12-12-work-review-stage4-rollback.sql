-- 评分、盲评与文件权限阶段 4 回滚（MySQL 8.0）
-- 仅在 review_score 为空时执行，避免丢弃维度名称和权重快照。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_work_review_stage4_rollback_safe//
CREATE PROCEDURE assert_work_review_stage4_rollback_safe()
BEGIN
  IF EXISTS (SELECT 1 FROM review_score LIMIT 1) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'review_score business rows exist; stage 4 rollback aborted';
  END IF;
END//
DELIMITER ;

CALL assert_work_review_stage4_rollback_safe();
DROP PROCEDURE assert_work_review_stage4_rollback_safe;

DELIMITER //
DROP PROCEDURE IF EXISTS restore_work_review_stage4//
CREATE PROCEDURE restore_work_review_stage4()
BEGIN
  IF EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'review_score'
       AND constraint_name = 'chk_review_score_weight'
  ) THEN
    ALTER TABLE review_score DROP CHECK chk_review_score_weight;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'review_score'
       AND constraint_name = 'chk_review_score_range'
  ) THEN
    ALTER TABLE review_score DROP CHECK chk_review_score_range;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'review_score'
       AND column_name = 'weight'
  ) THEN
    ALTER TABLE review_score DROP COLUMN weight;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'review_score'
       AND column_name = 'dimension_name'
  ) THEN
    ALTER TABLE review_score DROP COLUMN dimension_name;
  END IF;
END//
DELIMITER ;

CALL restore_work_review_stage4();
DROP PROCEDURE restore_work_review_stage4;

SELECT 'work_review_stage4_rolled_back' AS rollback_result;
