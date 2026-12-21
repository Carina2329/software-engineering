-- AI 规则与报名助手 v1 回滚脚本（MySQL 8.0）
-- 仅在确认无生产数据依赖时执行。

SET NAMES utf8mb4;

DELETE rm FROM sys_role_menu rm
JOIN sys_menu m ON m.id = rm.menu_id
WHERE m.perms = 'ai:trace:read';

DELETE FROM sys_menu
WHERE perms = 'ai:trace:read'
   OR path = '/admin/ai';

DROP TABLE IF EXISTS ai_feedback;
DROP TABLE IF EXISTS ai_call_log;
DROP TABLE IF EXISTS ai_message;
DROP TABLE IF EXISTS knowledge_chunk;
DROP TABLE IF EXISTS knowledge_doc;
