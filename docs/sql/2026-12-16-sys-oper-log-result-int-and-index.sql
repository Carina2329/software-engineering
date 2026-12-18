-- 操作日志结果字段扩容与日志查询索引（MySQL 8.0）
-- 仅用于尚未包含该变更的旧库；新库已由 2026-11-08-contest-db-base.sql 直接创建。
-- 脚本可重复执行。

SET NAMES utf8mb4;

DELIMITER $$
DROP PROCEDURE IF EXISTS upgrade_sys_oper_log_logging$$
CREATE PROCEDURE upgrade_sys_oper_log_logging()
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.TABLES
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'sys_oper_log'
    ) THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = '升级失败：当前数据库缺少 sys_oper_log 表';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'sys_oper_log'
          AND COLUMN_NAME = 'result'
          AND DATA_TYPE <> 'int'
    ) THEN
        ALTER TABLE sys_oper_log
            MODIFY COLUMN result INT NOT NULL
            COMMENT '执行结果：0成功，非0为业务或系统错误码';
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'sys_oper_log'
          AND INDEX_NAME = 'idx_oper_log_trace_id'
    ) THEN
        CREATE INDEX idx_oper_log_trace_id ON sys_oper_log (trace_id);
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'sys_oper_log'
          AND INDEX_NAME = 'idx_oper_log_created_at'
    ) THEN
        CREATE INDEX idx_oper_log_created_at ON sys_oper_log (created_at);
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'sys_oper_log'
          AND INDEX_NAME = 'idx_oper_log_module_time'
    ) THEN
        CREATE INDEX idx_oper_log_module_time ON sys_oper_log (module, created_at);
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'sys_oper_log'
          AND INDEX_NAME = 'idx_oper_log_result_time'
    ) THEN
        CREATE INDEX idx_oper_log_result_time ON sys_oper_log (result, created_at);
    END IF;
END$$
DELIMITER ;

CALL upgrade_sys_oper_log_logging();
DROP PROCEDURE upgrade_sys_oper_log_logging;
