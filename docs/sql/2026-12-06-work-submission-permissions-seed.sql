-- 作品提交权限种子（MySQL 8.0）
-- 可重复执行；前置：已执行基础业务权限种子和报名组织权限种子。

SET NAMES utf8mb4;

SET @contest_root_id = (
  SELECT id FROM sys_menu
  WHERE parent_id IS NULL AND menu_name = '竞赛中心' AND deleted = 0
  ORDER BY id LIMIT 1
);

SET @team_menu_id = (
  SELECT id FROM sys_menu
  WHERE parent_id = @contest_root_id
    AND menu_name = '报名组织'
    AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO sys_menu
  (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
   created_at, created_by, deleted, version)
SELECT @team_menu_id, '查询作品版本', 3, NULL, 'submission:list',
       100, 0, 1, NOW(), 0, 0, 0
WHERE @team_menu_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'submission:list' AND deleted = 0);

INSERT INTO sys_menu
  (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
   created_at, created_by, deleted, version)
SELECT @team_menu_id, '创建作品草稿', 3, NULL, 'submission:create',
       110, 0, 1, NOW(), 0, 0, 0
WHERE @team_menu_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'submission:create' AND deleted = 0);

INSERT INTO sys_menu
  (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
   created_at, created_by, deleted, version)
SELECT @team_menu_id, '查看作品详情', 3, NULL, 'submission:view',
       120, 0, 1, NOW(), 0, 0, 0
WHERE @team_menu_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'submission:view' AND deleted = 0);

INSERT INTO sys_menu
  (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
   created_at, created_by, deleted, version)
SELECT @team_menu_id, '保存作品草稿', 3, NULL, 'submission:update',
       130, 0, 1, NOW(), 0, 0, 0
WHERE @team_menu_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'submission:update' AND deleted = 0);

INSERT INTO sys_menu
  (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
   created_at, created_by, deleted, version)
SELECT @team_menu_id, '提交或撤回作品', 3, NULL, 'submission:submit',
       140, 0, 1, NOW(), 0, 0, 0
WHERE @team_menu_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'submission:submit' AND deleted = 0);

INSERT INTO sys_menu
  (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
   created_at, created_by, deleted, version)
SELECT @team_menu_id, '维护作品附件', 3, NULL, 'submission:file:add',
       150, 0, 1, NOW(), 0, 0, 0
WHERE @team_menu_id IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM sys_menu WHERE perms = 'submission:file:add' AND deleted = 0
  );

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m
  ON m.perms IN (
    'submission:list',
    'submission:create',
    'submission:view',
    'submission:update',
    'submission:submit',
    'submission:file:add'
  )
WHERE r.role_code = 'STUDENT'
  AND r.deleted = 0
  AND m.deleted = 0;

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m ON m.perms IN ('submission:list', 'submission:view')
WHERE r.role_code IN (
    'TEACHER',
    'ADMIN',
    'SCHOOL_ADMIN',
    'PROVINCE_ADMIN',
    'NATIONAL_ADMIN',
    'EVENT_MANAGER'
  )
  AND r.deleted = 0
  AND m.deleted = 0;

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m ON m.perms = 'file:download' AND m.deleted = 0
WHERE r.role_code IN (
    'TEACHER',
    'SCHOOL_ADMIN',
    'PROVINCE_ADMIN',
    'NATIONAL_ADMIN',
    'EVENT_MANAGER'
  )
  AND r.deleted = 0;
