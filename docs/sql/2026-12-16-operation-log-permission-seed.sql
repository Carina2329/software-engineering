-- 日志审计权限种子（MySQL 8.0）
-- 可重复执行；前置：已执行 2026-11-20-auth-dev-seed.sql。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER $$
DROP PROCEDURE IF EXISTS seed_operation_log_permission$$
CREATE PROCEDURE seed_operation_log_permission()
BEGIN
    DECLARE v_admin_root_id BIGINT DEFAULT NULL;
    DECLARE v_admin_role_id BIGINT DEFAULT NULL;
    DECLARE v_operation_log_menu_id BIGINT DEFAULT NULL;

    SET v_admin_root_id = (
        SELECT id
        FROM sys_menu
        WHERE parent_id IS NULL
          AND menu_name = '系统管理'
          AND deleted = 0
        ORDER BY id
        LIMIT 1
    );
    IF v_admin_root_id IS NULL THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = '日志权限种子失败：缺少“系统管理”根菜单，请先执行 2026-11-20-auth-dev-seed.sql';
    END IF;

    SET v_admin_role_id = (
        SELECT id
        FROM sys_role
        WHERE role_code = 'ADMIN'
          AND deleted = 0
        ORDER BY id
        LIMIT 1
    );
    IF v_admin_role_id IS NULL THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = '日志权限种子失败：缺少 ADMIN 角色，请先执行 2026-11-20-auth-dev-seed.sql';
    END IF;

    INSERT INTO sys_menu
        (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
         created_at, created_by, deleted, version)
    SELECT v_admin_root_id, '日志审计', 2, '/admin/operation-logs', 'system:log:list',
           40, 1, 1, NOW(), 0, 0, 0
    WHERE NOT EXISTS (
        SELECT 1
        FROM sys_menu
        WHERE perms = 'system:log:list'
          AND deleted = 0
    );

    SET v_operation_log_menu_id = (
        SELECT id
        FROM sys_menu
        WHERE parent_id = v_admin_root_id
          AND path = '/admin/operation-logs'
          AND perms = 'system:log:list'
          AND deleted = 0
        ORDER BY id
        LIMIT 1
    );
    IF v_operation_log_menu_id IS NULL THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = '日志权限种子失败：system:log:list 菜单冲突或创建不完整';
    END IF;

    INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
    SELECT v_admin_role_id, v_operation_log_menu_id;
END$$
DELIMITER ;

CALL seed_operation_log_permission();
DROP PROCEDURE seed_operation_log_permission;
