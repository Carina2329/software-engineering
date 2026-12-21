-- sys_user.email 字段加密结构迁移（MySQL 8.0）
-- 说明：本脚本只迁移结构，不写入明文邮箱，也不生成密文和盲索引。
-- 目标：
--   email      VARCHAR(1024) NULL
--   email_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL
--   UNIQUE KEY uk_sys_user_email_hash (email_hash)
--   DROP INDEX uk_sys_user_email
-- 执行顺序：备份并停止应用写入 → 执行本脚本 → 运行 Java 迁移命令 encrypt → verify → 启动新版应用。
-- 安全提醒：本脚本涉及公共表结构变更，禁止在共享库未验证迁移、校验、回滚前执行。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS apply_sys_user_email_encryption//
CREATE PROCEDURE apply_sys_user_email_encryption()
BEGIN
  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'sys_user'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'sys_user table is missing';
  END IF;

  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'sys_user'
       AND column_name = 'email'
  ) THEN
    ALTER TABLE sys_user
      ADD COLUMN email VARCHAR(1024) NULL
        COMMENT '登录邮箱密文，格式 v1:<iv>:<ciphertext+tag>' AFTER password_hash;
  END IF;

  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'sys_user'
       AND column_name = 'email_hash'
  ) THEN
    ALTER TABLE sys_user
      ADD COLUMN email_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL
        COMMENT '邮箱 HMAC-SHA256 盲索引' AFTER email;
  ELSE
    ALTER TABLE sys_user
      MODIFY COLUMN email_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL
        COMMENT '邮箱 HMAC-SHA256 盲索引';
  END IF;

  -- 先建立盲索引唯一约束，再移除旧邮箱唯一索引；迁移期间必须停止应用写入。
  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'sys_user'
       AND index_name = 'uk_sys_user_email_hash'
  ) THEN
    ALTER TABLE sys_user
      ADD UNIQUE KEY uk_sys_user_email_hash (email_hash);
  END IF;

  -- 旧唯一索引位于 VARCHAR(128) 上，必须先删除，否则扩展为 VARCHAR(1024)
  -- 会超过 MySQL utf8mb4 索引键长度上限。
  IF EXISTS (
    SELECT 1
      FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'sys_user'
       AND index_name = 'uk_sys_user_email'
  ) THEN
    ALTER TABLE sys_user DROP INDEX uk_sys_user_email;
  END IF;

  IF EXISTS (
    SELECT 1
      FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'sys_user'
       AND column_name = 'email'
       AND (LOWER(DATA_TYPE) <> 'varchar' OR CHARACTER_MAXIMUM_LENGTH <> 1024)
  ) THEN
    ALTER TABLE sys_user
      MODIFY COLUMN email VARCHAR(1024) NULL
        COMMENT '登录邮箱密文，格式 v1:<iv>:<ciphertext+tag>';
  END IF;
END//
DELIMITER ;

CALL apply_sys_user_email_encryption();
DROP PROCEDURE apply_sys_user_email_encryption;

SELECT 'sys_user_email_encryption_schema_applied' AS migration_result;