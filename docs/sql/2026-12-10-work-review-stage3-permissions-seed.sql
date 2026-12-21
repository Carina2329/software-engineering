-- 评审管理权限种子（MySQL 8.0，可重复执行）
SET NAMES utf8mb4;

SET @contest_root_id = (
  SELECT id FROM sys_menu
  WHERE parent_id IS NULL AND menu_name = '竞赛中心' AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO sys_menu
  (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
   created_at, created_by, deleted, version)
SELECT @contest_root_id, '评审管理', 2, '/admin/reviews', NULL,
       60, 1, 1, NOW(), 0, 0, 0
WHERE @contest_root_id IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM sys_menu
    WHERE parent_id = @contest_root_id
      AND (menu_name = '评审管理' OR path = '/admin/reviews')
      AND deleted = 0
  );

SET @review_menu_id = (
  SELECT id FROM sys_menu
  WHERE parent_id = @contest_root_id
    AND path = '/admin/reviews'
    AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT IGNORE INTO sys_menu
  (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
   created_at, created_by, deleted, version)
SELECT @review_menu_id, x.menu_name, 3, NULL, x.perms, x.sort_no, 0, 1,
       NOW(), 0, 0, 0
FROM (
  SELECT '查询评分维度' menu_name, 'review:rubric:list' perms, 10 sort_no
  UNION ALL SELECT '新增评分维度', 'review:rubric:create', 20
  UNION ALL SELECT '修改评分维度', 'review:rubric:update', 30
  UNION ALL SELECT '删除评分维度', 'review:rubric:delete', 40
  UNION ALL SELECT '查询评审任务', 'review:assignment:list', 50
  UNION ALL SELECT '分配评审任务', 'review:assignment:create', 60
  UNION ALL SELECT '查看盲评任务', 'review:assignment:view', 70
  UNION ALL SELECT '取消评审任务', 'review:assignment:cancel', 80
  UNION ALL SELECT '查看评审进度', 'review:progress:view', 90
  UNION ALL SELECT '查看评审结果', 'review:result:view', 100
  UNION ALL SELECT '提交评分', 'review:score:submit', 110
) x
WHERE @review_menu_id IS NOT NULL;

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m
  ON m.perms LIKE 'review:%'
 AND m.deleted = 0
WHERE r.role_code IN (
    'ADMIN', 'SCHOOL_ADMIN', 'PROVINCE_ADMIN',
    'NATIONAL_ADMIN', 'EVENT_MANAGER'
  )
  AND r.deleted = 0;

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m
  ON m.perms IN (
    'review:rubric:list', 'review:assignment:list',
    'review:assignment:view', 'review:score:submit', 'file:download'
  )
 AND m.deleted = 0
WHERE r.role_code = 'REVIEWER'
  AND r.deleted = 0;
