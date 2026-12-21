-- 评分、盲评与文件权限阶段 4 结构（MySQL 8.0）
-- 前置：阶段 1 foundation/backfill 与阶段 3 migration 已完成。
-- 规则：review_score 保存评分时的维度名称和权重快照，历史评分必须可完整回填。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS apply_work_review_stage4//
CREATE PROCEDURE apply_work_review_stage4()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'review_score'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'review_rubric'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'review_score stage 4 requires review_score and review_rubric';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'review_score'
       AND column_name = 'dimension_name'
  ) THEN
    ALTER TABLE review_score
      ADD COLUMN dimension_name VARCHAR(64) DEFAULT NULL
        COMMENT '评分时的维度名称快照'
        AFTER rubric_id;
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'review_score'
       AND column_name = 'weight'
  ) THEN
    ALTER TABLE review_score
      ADD COLUMN weight DECIMAL(5,2) DEFAULT NULL
        COMMENT '评分时的权重快照'
        AFTER dimension_name;
  END IF;

  UPDATE review_score score
  JOIN review_rubric rubric ON rubric.id = score.rubric_id
     SET score.dimension_name = COALESCE(score.dimension_name, rubric.dimension_name),
         score.weight = COALESCE(score.weight, rubric.weight)
   WHERE score.dimension_name IS NULL OR score.weight IS NULL;

  IF EXISTS (
    SELECT 1 FROM review_score
     WHERE dimension_name IS NULL OR weight IS NULL
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'review_score contains rows that cannot be backfilled from review_rubric';
  END IF;

  ALTER TABLE review_score
    MODIFY COLUMN dimension_name VARCHAR(64) NOT NULL
      COMMENT '评分时的维度名称快照',
    MODIFY COLUMN weight DECIMAL(5,2) NOT NULL
      COMMENT '评分时的权重快照';

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'review_score'
       AND constraint_name = 'chk_review_score_range'
  ) THEN
    ALTER TABLE review_score
      ADD CONSTRAINT chk_review_score_range CHECK (score BETWEEN 0 AND 100);
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.table_constraints
     WHERE constraint_schema = DATABASE()
       AND table_name = 'review_score'
       AND constraint_name = 'chk_review_score_weight'
  ) THEN
    ALTER TABLE review_score
      ADD CONSTRAINT chk_review_score_weight CHECK (weight > 0 AND weight <= 100);
  END IF;
END//
DELIMITER ;

CALL apply_work_review_stage4();
DROP PROCEDURE apply_work_review_stage4;

SELECT 'work_review_stage4_applied' AS stage4_result;
