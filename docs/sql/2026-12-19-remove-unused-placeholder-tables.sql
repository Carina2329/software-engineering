-- 未使用占位表清理（MySQL 8.0）
-- 版本：1.0.0（2026-12-19）
-- 范围：ai_precheck、ai_precheck_report、result_publication、appeal。
-- 说明：
--   1. 当前后端、前端和测试均无实体、Mapper、Service、Controller 或接口调用引用这 4 张表。
--   2. 新库使用的 2026-11-08-contest-db-base.sql 已不再创建这 4 张表。
--   3. 本脚本仅用于清理旧库；4 张表必须全部存在且为空才执行删除，任一张非空都会中止。
--   4. 不删除历史兼容表 team_registration_attachment，也不修改任何业务表或业务数据。
--   5. DDL 会隐式提交，执行前仍须备份数据库，并确认没有旧版本应用仍在写入。
--   6. 脚本可重复执行；表已不存在的环境会直接通过最终断言。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS cleanup_unused_placeholder_tables//
CREATE PROCEDURE cleanup_unused_placeholder_tables()
BEGIN
  IF EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_precheck'
       AND table_type = 'BASE TABLE'
  ) THEN
    SET @placeholder_row_count = NULL;
    SET @count_sql = 'SELECT COUNT(*) INTO @placeholder_row_count FROM `ai_precheck`';
    PREPARE count_stmt FROM @count_sql;
    EXECUTE count_stmt;
    DEALLOCATE PREPARE count_stmt;
    IF @placeholder_row_count <> 0 THEN
      SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'ai_precheck is not empty; cleanup aborted';
    END IF;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_precheck_report'
       AND table_type = 'BASE TABLE'
  ) THEN
    SET @placeholder_row_count = NULL;
    SET @count_sql = 'SELECT COUNT(*) INTO @placeholder_row_count FROM `ai_precheck_report`';
    PREPARE count_stmt FROM @count_sql;
    EXECUTE count_stmt;
    DEALLOCATE PREPARE count_stmt;
    IF @placeholder_row_count <> 0 THEN
      SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'ai_precheck_report is not empty; cleanup aborted';
    END IF;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'result_publication'
       AND table_type = 'BASE TABLE'
  ) THEN
    SET @placeholder_row_count = NULL;
    SET @count_sql = 'SELECT COUNT(*) INTO @placeholder_row_count FROM `result_publication`';
    PREPARE count_stmt FROM @count_sql;
    EXECUTE count_stmt;
    DEALLOCATE PREPARE count_stmt;
    IF @placeholder_row_count <> 0 THEN
      SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'result_publication is not empty; cleanup aborted';
    END IF;
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'appeal'
       AND table_type = 'BASE TABLE'
  ) THEN
    SET @placeholder_row_count = NULL;
    SET @count_sql = 'SELECT COUNT(*) INTO @placeholder_row_count FROM `appeal`';
    PREPARE count_stmt FROM @count_sql;
    EXECUTE count_stmt;
    DEALLOCATE PREPARE count_stmt;
    IF @placeholder_row_count <> 0 THEN
      SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'appeal is not empty; cleanup aborted';
    END IF;
  END IF;

  DROP TABLE IF EXISTS `ai_precheck`;
  DROP TABLE IF EXISTS `ai_precheck_report`;
  DROP TABLE IF EXISTS `result_publication`;
  DROP TABLE IF EXISTS `appeal`;

  IF EXISTS (
    SELECT 1 FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name IN ('ai_precheck', 'ai_precheck_report', 'result_publication', 'appeal')
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'unused placeholder table cleanup did not complete';
  END IF;
END//
DELIMITER ;

CALL cleanup_unused_placeholder_tables();
DROP PROCEDURE cleanup_unused_placeholder_tables;
