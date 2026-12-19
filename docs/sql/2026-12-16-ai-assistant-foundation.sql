-- AI 规则与报名助手 v1 基础表（MySQL 8.0）
-- 版本：1.0.0（2026-12-16）
-- 用途：
--   新增 knowledge_doc、knowledge_chunk、ai_message、ai_call_log、ai_feedback。
-- 约束：
--   1. 知识库原件只复用公共 StorageService（SeaweedFS/local），不产生 file 记录。
--   2. 会话元信息由 ai_message 聚合，不建 ai_conversation。
--   3. 本脚本可重复执行；不删除、不覆盖现有业务数据。
--   4. 隐私保留：ai_message 的用户原文落库前脱敏（手机号/邮箱/8-20 位长数字），
--      用户与助手消息只保留 30 天；ai_call_log 只存调用元数据，保留 90 天；
--      两者均由 AiMessageRetentionService 每日 03:30 清理，不保存 prompt、回答原文、
--      姓名、学号或邮箱。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

CREATE TABLE IF NOT EXISTS knowledge_doc (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  title VARCHAR(255) NOT NULL COMMENT '文档标题',
  scope_type VARCHAR(16) NOT NULL COMMENT 'GLOBAL/PROVINCE/CONTEST/EDITION/SCHOOL',
  scope_id VARCHAR(64) NOT NULL COMMENT '范围业务主键，GLOBAL 固定为 0',
  province_code VARCHAR(16) DEFAULT NULL COMMENT '省级范围编码',
  contest_id BIGINT DEFAULT NULL COMMENT '竞赛系列 ID',
  edition_id BIGINT DEFAULT NULL COMMENT '届次 ID',
  school_id BIGINT DEFAULT NULL COMMENT '学校 ID',
  storage_type VARCHAR(16) NOT NULL COMMENT '存储类型：local/seaweedfs',
  storage_path VARCHAR(512) NOT NULL COMMENT '存储相对路径',
  sha256 CHAR(64) NOT NULL COMMENT '原件 SHA-256',
  file_size BIGINT NOT NULL COMMENT '原件字节数',
  original_name VARCHAR(255) NOT NULL COMMENT '原始文件名',
  mime_type VARCHAR(128) DEFAULT NULL COMMENT 'MIME 类型',
  version INT NOT NULL DEFAULT 1 COMMENT '文档版本号',
  status VARCHAR(16) NOT NULL DEFAULT 'UPLOADED' COMMENT 'UPLOADED/PARSING/EMBEDDED/READY/PUBLISHED/FAILED/ARCHIVED',
  effective_from DATETIME DEFAULT NULL COMMENT '生效开始时间',
  effective_to DATETIME DEFAULT NULL COMMENT '生效结束时间',
  uploaded_by BIGINT NOT NULL COMMENT '上传人',
  published_at DATETIME DEFAULT NULL COMMENT '发布时间',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_knowledge_doc_scope_sha (sha256, scope_type, scope_id),
  KEY idx_knowledge_doc_edition (edition_id),
  KEY idx_knowledge_doc_status (status),
  KEY idx_knowledge_doc_scope (scope_type, scope_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 知识库文档注册与版本';

CREATE TABLE IF NOT EXISTS knowledge_chunk (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  doc_id BIGINT NOT NULL COMMENT 'knowledge_doc.id',
  doc_version INT NOT NULL COMMENT '文档版本号',
  chunk_no INT NOT NULL COMMENT '块序号',
  section_path VARCHAR(255) DEFAULT NULL COMMENT '章节路径',
  page_no INT DEFAULT NULL COMMENT '页码（MD/TXT 可为空）',
  content TEXT NOT NULL COMMENT '切片正文',
  token_count INT DEFAULT NULL COMMENT '估算 token 数',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_knowledge_chunk_doc_version_no (doc_id, doc_version, chunk_no),
  KEY idx_knowledge_chunk_doc (doc_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 知识库切片元数据，不设 status';

CREATE TABLE IF NOT EXISTS ai_message (
  id BIGINT NOT NULL COMMENT '主键，由应用生成雪花 ID',
  user_id BIGINT NOT NULL COMMENT '所属用户',
  conversation_id VARCHAR(64) NOT NULL COMMENT '会话 ID（Redis TTL 30 分钟）',
  role VARCHAR(16) NOT NULL COMMENT 'USER/ASSISTANT/SYSTEM',
  content TEXT NOT NULL COMMENT '消息正文；USER 原文落库前脱敏，消息保留 30 天',
  citations_json LONGTEXT DEFAULT NULL COMMENT '引用列表 JSON',
  facts_json LONGTEXT DEFAULT NULL COMMENT '事实与 verdict JSON',
  trace_id VARCHAR(64) DEFAULT NULL COMMENT '调用 trace',
  deleted TINYINT NOT NULL DEFAULT 0,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_ai_message_user_conversation (user_id, conversation_id),
  KEY idx_ai_message_trace (trace_id),
  KEY idx_ai_message_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 会话消息；USER 原文脱敏，保留 30 天';

CREATE TABLE IF NOT EXISTS ai_call_log (
  id BIGINT NOT NULL COMMENT '主键，由应用生成雪花 ID',
  trace_id VARCHAR(64) NOT NULL COMMENT '复用全站 trace_id',
  user_id BIGINT NOT NULL COMMENT '用户',
  conversation_id VARCHAR(64) DEFAULT NULL,
  message_id BIGINT DEFAULT NULL,
  intent VARCHAR(32) DEFAULT NULL COMMENT '路由意图',
  prompt_version VARCHAR(32) DEFAULT NULL,
  model VARCHAR(128) DEFAULT NULL,
  tokens_in INT DEFAULT NULL,
  tokens_out INT DEFAULT NULL,
  model_first_token_ms BIGINT DEFAULT NULL,
  first_byte_ms BIGINT DEFAULT NULL,
  total_ms BIGINT DEFAULT NULL,
  tool_json LONGTEXT DEFAULT NULL COMMENT '工具调用摘要（不含敏感原文）',
  retrieval_json LONGTEXT DEFAULT NULL COMMENT '检索命中的 chunk_id 与分数',
  guard_json LONGTEXT DEFAULT NULL COMMENT '引用与资格覆盖校验结果',
  status VARCHAR(16) NOT NULL COMMENT 'OK/REFUSED/DEGRADED/ERROR',
  error_code INT DEFAULT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_ai_call_log_trace (trace_id),
  KEY idx_ai_call_log_user_time (user_id, created_at),
  KEY idx_ai_call_log_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 调用可观测日志；只存元数据，保留 90 天';

CREATE TABLE IF NOT EXISTS ai_feedback (
  id BIGINT NOT NULL COMMENT '主键，由应用生成雪花 ID',
  message_id BIGINT NOT NULL COMMENT 'ai_message.id',
  user_id BIGINT NOT NULL COMMENT '提交人',
  rating VARCHAR(16) NOT NULL COMMENT 'UP/DOWN',
  reason VARCHAR(255) DEFAULT NULL COMMENT '脱敏限长后的原因',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_ai_feedback_message_user (message_id, user_id),
  KEY idx_ai_feedback_message (message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 回答反馈';

-- 权限：AI 调用明细只读。AI 菜单/按钮在 v1 不带前端页面，visible=0。
SET @contest_root_id = (
  SELECT id FROM sys_menu
  WHERE parent_id IS NULL AND menu_name = '竞赛中心' AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO sys_menu
  (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
   created_at, created_by, deleted, version)
SELECT @contest_root_id, 'AI 助手', 2, '/admin/ai', NULL,
       90, 0, 1, NOW(), 0, 0, 0
WHERE @contest_root_id IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM sys_menu
    WHERE parent_id = @contest_root_id
      AND (menu_name = 'AI 助手' OR path = '/admin/ai')
      AND deleted = 0
  );

SET @ai_menu_id = (
  SELECT id FROM sys_menu
  WHERE path = '/admin/ai' AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT IGNORE INTO sys_menu
  (parent_id, menu_name, menu_type, path, perms, sort_no, visible, status,
   created_at, created_by, deleted, version)
SELECT @ai_menu_id, '查看 AI 调用明细', 3, NULL, 'ai:trace:read', 10, 0, 1,
       NOW(), 0, 0, 0
WHERE @ai_menu_id IS NOT NULL;

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m
  ON m.perms = 'ai:trace:read'
 AND m.deleted = 0
WHERE r.role_code = 'ADMIN'
  AND r.deleted = 0;
