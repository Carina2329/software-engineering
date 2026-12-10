-- 评分维度与评审任务阶段 3 结构（MySQL 8.0）
SET NAMES utf8mb4;
SET time_zone = '+08:00';

UPDATE review_rubric
   SET score_range = '0-100'
 WHERE score_range IN ('0', '0-100');

DELIMITER //
DROP PROCEDURE IF EXISTS apply_review_stage3//
CREATE PROCEDURE apply_review_stage3()
BEGIN
  IF EXISTS (
    SELECT 1 FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'review_rubric'
       AND index_name = 'uk_rubric_edition_name'
  ) THEN
    ALTER TABLE review_rubric DROP INDEX uk_rubric_edition_name;
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'review_rubric'
       AND column_name = 'active_name'
  ) THEN
    ALTER TABLE review_rubric
      ADD COLUMN active_name VARCHAR(64)
        GENERATED ALWAYS AS (
          CASE WHEN deleted = 0 THEN dimension_name ELSE NULL END
        ) STORED;
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'review_rubric'
       AND index_name = 'uk_review_rubric_active_name'
  ) THEN
    ALTER TABLE review_rubric
      ADD UNIQUE KEY uk_review_rubric_active_name (edition_id, active_name);
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'review_rubric'
       AND constraint_name = 'chk_review_rubric_range'
  ) THEN
    ALTER TABLE review_rubric
      ADD CONSTRAINT chk_review_rubric_range CHECK (score_range = '0-100'),
      ADD CONSTRAINT chk_review_rubric_weight CHECK (weight > 0 AND weight <= 100),
      ADD CONSTRAINT chk_review_rubric_sort CHECK (sort_no BETWEEN 1 AND 10);
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'review_assignment'
       AND column_name = 'cancel_reason'
  ) THEN
    ALTER TABLE review_assignment
      ADD COLUMN cancel_reason VARCHAR(500) DEFAULT NULL AFTER submitted_at,
      ADD COLUMN cancelled_at DATETIME DEFAULT NULL AFTER cancel_reason,
      ADD COLUMN cancelled_by BIGINT DEFAULT NULL AFTER cancelled_at;
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'review_assignment'
       AND index_name = 'uk_review_assignment_history'
  ) THEN
    ALTER TABLE review_assignment
      ADD UNIQUE KEY uk_review_assignment_history (submission_id, reviewer_id);
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'review_assignment'
       AND constraint_name = 'chk_review_assignment_status'
  ) THEN
    ALTER TABLE review_assignment
      ADD CONSTRAINT chk_review_assignment_status CHECK (status BETWEEN 1 AND 4);
  END IF;
END//
DELIMITER ;

CALL apply_review_stage3();
DROP PROCEDURE apply_review_stage3;

SELECT 'work_review_stage3_applied' AS stage3_result;
