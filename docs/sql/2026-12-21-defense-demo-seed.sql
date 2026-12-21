-- 答辩演示数据（仅用于 INIT_DEMO_DATA=true 的隔离演示环境）
-- 目标：
--   1. 10 个带分类和完整简介的竞赛，支撑全文检索与分类推荐；
--   2. 多个已发布且正在报名的届次，每个活跃演示届次都有赛道、材料和评分维度；
--   3. 教师、评委、学生和不同审核状态的演示账号；
--   4. “公示演示届”全部作品均已完成评分，开放成绩排名和 Excel 导出；
--   5. “评审中演示届”的评分截止时间仍在未来，包含完成、评审中和待评审三份作品；
--   6. 同时提供待教师确认、待管理员终审、已通过和学校归属待审核数据。
--
-- 安全边界：
--   - 本脚本只由 docker/init/02-demo-data.sh 在演示环境执行；
--   - 可重复执行，不删除现有业务数据；
--   - 不创建真实邮箱、密码明文、Token 或外部敏感信息。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

SET @admin_id = (
  SELECT id FROM sys_user WHERE username = 'admin_demo' AND deleted = 0 ORDER BY id LIMIT 1
);
SET @student_a_id = (
  SELECT id FROM sys_user WHERE username = 'student_a' AND deleted = 0 ORDER BY id LIMIT 1
);
SET @school_a_id = (
  SELECT id FROM organization WHERE org_code = 'SC-SCHOOL-A' AND deleted = 0 ORDER BY id LIMIT 1
);
SET @school_b_id = (
  SELECT id FROM organization WHERE org_code = 'SC-SCHOOL-B' AND deleted = 0 ORDER BY id LIMIT 1
);
SET @province_org_id = (
  SELECT id FROM organization WHERE org_code = 'SC-PROVINCE-ORG' AND deleted = 0 ORDER BY id LIMIT 1
);
SET @national_org_id = (
  SELECT id FROM organization WHERE org_code = 'NATIONAL-ORG' AND deleted = 0 ORDER BY id LIMIT 1
);

-- 1. 演示账号：密码哈希复用现有开发演示账号，不新增明文密码。
UPDATE sys_user
SET real_name = COALESCE(NULLIF(real_name, ''), '演示学生 A'),
    school_id = COALESCE(school_id, @school_a_id),
    school_verification_status = 'VERIFIED',
    school_reviewed_by = COALESCE(school_reviewed_by, @admin_id),
    school_reviewed_at = COALESCE(school_reviewed_at, NOW()),
    school_review_reason = '答辩演示数据初始化',
    college = COALESCE(college, '计算机学院'),
    major = COALESCE(major, '软件工程'),
    grade = COALESCE(grade, '2024'),
    student_no = COALESCE(NULLIF(student_no, ''), 'S20240001'),
    updated_by = @admin_id
WHERE id = @student_a_id;

INSERT INTO sys_user
  (username, real_name, password_hash, email, student_no, school_id,
   school_verification_status, school_reviewed_by, school_reviewed_at, school_review_reason,
   college, major, grade, status, created_by, version)
SELECT 'student_c', '演示学生 C', u.password_hash, NULL, 'S20240002', @school_a_id,
       'VERIFIED', @admin_id, NOW(), '答辩演示数据初始化',
       '计算机学院', '软件工程', '2024', 1, @admin_id, 0
FROM sys_user u
WHERE u.username = 'student_a' AND u.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'student_c' AND deleted = 0);

INSERT INTO sys_user
  (username, real_name, password_hash, email, student_no, school_id,
   school_verification_status, school_reviewed_by, school_reviewed_at, school_review_reason,
   college, major, grade, status, created_by, version)
SELECT 'student_d', '演示学生 D', u.password_hash, NULL, 'S20240003', @school_a_id,
       'VERIFIED', @admin_id, NOW(), '答辩演示数据初始化',
       '计算机学院', '软件工程', '2024', 1, @admin_id, 0
FROM sys_user u
WHERE u.username = 'student_a' AND u.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'student_d' AND deleted = 0);

INSERT INTO sys_user
  (username, real_name, password_hash, email, school_id,
   school_verification_status, school_reviewed_by, school_reviewed_at, school_review_reason,
   college, title, research_area, max_teams, status, created_by, version)
SELECT 'teacher_demo', '演示指导教师', u.password_hash, NULL, @school_a_id,
       'VERIFIED', @admin_id, NOW(), '答辩演示数据初始化',
       '计算机学院', '副教授', '软件工程与竞赛指导', 5, 1, @admin_id, 0
FROM sys_user u
WHERE u.username = 'admin_demo' AND u.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'teacher_demo' AND deleted = 0);

INSERT INTO sys_user
  (username, real_name, password_hash, email, school_id,
   school_verification_status, school_reviewed_by, school_reviewed_at, school_review_reason,
   college, title, research_area, status, created_by, version)
SELECT 'reviewer_a', '评审专家甲', u.password_hash, NULL, @school_a_id,
       'VERIFIED', @admin_id, NOW(), '答辩演示数据初始化',
       '计算机学院', '教授', '软件工程与项目评审', 1, @admin_id, 0
FROM sys_user u
WHERE u.username = 'admin_demo' AND u.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'reviewer_a' AND deleted = 0);

INSERT INTO sys_user
  (username, real_name, password_hash, email, school_id,
   school_verification_status, school_reviewed_by, school_reviewed_at, school_review_reason,
   college, title, research_area, status, created_by, version)
SELECT 'reviewer_b', '评审专家乙', u.password_hash, NULL, @school_a_id,
       'VERIFIED', @admin_id, NOW(), '答辩演示数据初始化',
       '计算机学院', '副教授', '软件工程与质量保障', 1, @admin_id, 0
FROM sys_user u
WHERE u.username = 'admin_demo' AND u.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'reviewer_b' AND deleted = 0);

INSERT IGNORE INTO sys_user_role (user_id, role_id)
SELECT u.id, r.id
FROM sys_user u
JOIN sys_role r ON r.role_code = 'STUDENT' AND r.deleted = 0
WHERE u.username IN ('student_c', 'student_d', 'student_hunan') AND u.deleted = 0;

INSERT IGNORE INTO sys_user_role (user_id, role_id)
SELECT u.id, r.id
FROM sys_user u
JOIN sys_role r ON r.role_code = 'TEACHER' AND r.deleted = 0
WHERE u.username = 'teacher_demo' AND u.deleted = 0;

INSERT IGNORE INTO sys_user_role (user_id, role_id)
SELECT u.id, r.id
FROM sys_user u
JOIN sys_role r ON r.role_code = 'REVIEWER' AND r.deleted = 0
WHERE u.username IN ('reviewer_a', 'reviewer_b') AND u.deleted = 0;

-- 2. 十个带学科分类的竞赛，覆盖四类检索词与三个竞赛级别。
INSERT INTO contest
  (contest_name, series_code, level, organizer, intro, category, created_by, version)
VALUES
  ('软件工程创新挑战赛', 'BIZ-CORE-DEMO-SERIES', 'SCHOOL', '软件工程课程组',
   '面向软件工程实践与 Web 应用开发，学生围绕真实校园场景完成需求分析、系统设计、编码实现和团队协作，提交可运行作品与项目说明。',
   'PROGRAMMING', @admin_id, 0),
  ('全国大学生统计建模大赛', 'SERIES-STAT-MODEL', 'NATIONAL', '全国赛事组委会',
   '围绕数学建模、统计分析与数据预测，使用统计模型和数据可视化解决现实问题，鼓励跨专业协作与严谨论证。',
   'MATH_MODELING', @admin_id, 0),
  ('四川省软件设计大赛', 'SERIES-SICHUAN-SOFT', 'PROVINCE', '四川省教育厅',
   '面向四川省高校学生的软件设计与工程实践竞赛，涵盖算法、程序设计、数据库应用和软件工程规范。',
   'PROGRAMMING', @admin_id, 0),
  ('数据分析与统计建模挑战赛', 'DEMO-STAT-ANALYSIS-SCHOOL', 'SCHOOL', '四川A大学理学院',
   '以真实数据集为对象，练习数据清洗、统计分析、预测建模和结果解释，适合数学建模与数据分析方向的学生组队参加。',
   'MATH_MODELING', @admin_id, 0),
  ('四川省大学生数学建模竞赛', 'DEMO-MATH-MODELING-PROVINCE', 'PROVINCE', '四川省数学建模组委会',
   '围绕优化模型、概率统计、微分方程和机器学习建模开展限时竞赛，强调问题抽象、模型验证和论文表达。',
   'MATH_MODELING', @admin_id, 0),
  ('全国大学生算法与程序设计竞赛', 'DEMO-ALGORITHM-PROGRAMMING', 'NATIONAL', '全国计算机教育协会',
   '测试学生的算法设计、程序实现和复杂问题求解能力，覆盖数据结构、图论、动态规划与工程化编码规范。',
   'PROGRAMMING', @admin_id, 0),
  ('全国大学生电子设计竞赛模拟赛', 'DEMO-ELECTRONIC-DESIGN-NATIONAL', 'NATIONAL', '全国电子设计竞赛组委会',
   '围绕电路设计、嵌入式系统、传感器控制和电源管理完成电子作品，重点考察软硬件协同与现场调试能力。',
   'ELECTRONIC_DESIGN', @admin_id, 0),
  ('校园智能硬件与嵌入式设计赛', 'DEMO-SMART-HARDWARE-SCHOOL', 'SCHOOL', '四川A大学电子信息学院',
   '面向校园智能硬件与物联网应用，鼓励使用单片机、嵌入式开发、无线通信和传感器完成可演示的实物原型。',
   'ELECTRONIC_DESIGN', @admin_id, 0),
  ('大学生创新创业项目挑战赛', 'DEMO-INNOVATION-SCHOOL', 'SCHOOL', '四川A大学创新创业中心',
   '以创新创业为主题，要求学生提出真实问题、设计商业计划、验证用户需求并形成可落地的创新项目方案。',
   'INNOVATION', @admin_id, 0),
  ('四川省数字创新与创业计划赛', 'DEMO-DIGITAL-INNOVATION-PROVINCE', 'PROVINCE', '四川省创新创业指导中心',
   '面向数字经济和创新创业实践，关注商业模式、社会价值、技术可行性和项目路演，支持跨学院团队参赛。',
   'INNOVATION', @admin_id, 0)
ON DUPLICATE KEY UPDATE
  contest_name = VALUES(contest_name),
  level = VALUES(level),
  organizer = VALUES(organizer),
  intro = VALUES(intro),
  category = VALUES(category),
  updated_by = @admin_id,
  deleted = 0,
  deleted_at = NULL;

-- 3. 整理已有演示届次，并准备正在报名的公开届次。
UPDATE contest_edition e
JOIN contest c ON c.id = e.contest_id
SET e.edition_name = '2027年软件工程创新挑战赛（自拟项目组）',
    e.year = 2027,
    e.owner_org_id = @school_a_id,
    e.level = 'SCHOOL',
    e.school_id = @school_a_id,
    e.province_code = NULL,
    e.status = 4,
    e.visibility = 'SCHOOL',
    e.register_deadline = DATE_SUB(NOW(), INTERVAL 100 DAY),
    e.work_deadline = DATE_SUB(NOW(), INTERVAL 60 DAY),
    e.review_start = DATE_SUB(NOW(), INTERVAL 45 DAY),
    e.publish_start = DATE_SUB(NOW(), INTERVAL 10 DAY),
    e.publish_end = DATE_ADD(NOW(), INTERVAL 20 DAY),
    e.min_team_size = 3,
    e.max_team_size = 5,
    e.team_size_mode = 'RANGE',
    e.max_teams_per_teacher = 5,
    e.entry_mode = 'OPEN',
    e.cross_school_team_allowed = 0,
    e.updated_by = @admin_id,
    e.deleted = 0
WHERE c.series_code = 'BIZ-CORE-DEMO-SERIES'
  AND e.edition_name = '2026 统一赛题不限量测试届';

UPDATE contest_edition e
JOIN contest c ON c.id = e.contest_id
SET e.edition_name = '2026年软件工程挑战赛三人组历史届',
    e.status = 5,
    e.visibility = 'DRAFT',
    e.updated_by = @admin_id
WHERE c.series_code = 'BIZ-CORE-DEMO-SERIES'
  AND e.edition_name = '2026 固定三人限额赛题测试届';

UPDATE contest_edition e
JOIN contest c ON c.id = e.contest_id
SET e.edition_name = '2026年软件工程挑战赛自拟项目历史届',
    e.status = 5,
    e.visibility = 'DRAFT',
    e.updated_by = @admin_id
WHERE c.series_code = 'BIZ-CORE-DEMO-SERIES'
  AND e.edition_name = '2026 自拟项目测试届';

UPDATE contest_edition e
JOIN contest c ON c.id = e.contest_id
SET e.edition_name = '2026年软件工程挑战赛无赛题历史届',
    e.status = 5,
    e.visibility = 'DRAFT',
    e.updated_by = @admin_id
WHERE c.series_code = 'BIZ-CORE-DEMO-SERIES'
  AND e.edition_name = '2026 无赛题固定四人测试届';

UPDATE contest_edition e
JOIN contest c ON c.id = e.contest_id
SET e.edition_name = '2027年四川A大学统计建模校赛',
    e.year = 2027,
    e.owner_org_id = @school_a_id,
    e.level = 'SCHOOL',
    e.school_id = @school_a_id,
    e.province_code = NULL,
    e.status = 1,
    e.visibility = 'SCHOOL',
    e.register_deadline = DATE_ADD(NOW(), INTERVAL 45 DAY),
    e.work_deadline = DATE_ADD(NOW(), INTERVAL 120 DAY),
    e.review_start = DATE_ADD(NOW(), INTERVAL 135 DAY),
    e.publish_start = DATE_ADD(NOW(), INTERVAL 150 DAY),
    e.publish_end = DATE_ADD(NOW(), INTERVAL 165 DAY),
    e.min_team_size = 3,
    e.max_team_size = 5,
    e.team_size_mode = 'RANGE',
    e.max_teams_per_teacher = 5,
    e.entry_mode = 'OPEN',
    e.cross_school_team_allowed = 0,
    e.updated_by = @admin_id
WHERE c.series_code = 'SERIES-STAT-MODEL'
  AND e.edition_name = '2026年A大学统计建模校赛';

UPDATE contest_edition e
JOIN contest c ON c.id = e.contest_id
SET e.edition_name = '2027年四川B大学统计建模校赛',
    e.year = 2027,
    e.status = 1,
    e.visibility = 'SCHOOL',
    e.register_deadline = DATE_ADD(NOW(), INTERVAL 50 DAY),
    e.work_deadline = DATE_ADD(NOW(), INTERVAL 125 DAY),
    e.review_start = DATE_ADD(NOW(), INTERVAL 140 DAY),
    e.publish_start = DATE_ADD(NOW(), INTERVAL 155 DAY),
    e.publish_end = DATE_ADD(NOW(), INTERVAL 170 DAY),
    e.updated_by = @admin_id
WHERE c.series_code = 'SERIES-STAT-MODEL'
  AND e.edition_name = '2026年B大学统计建模校赛';

UPDATE contest_edition e
JOIN contest c ON c.id = e.contest_id
SET e.edition_name = '2027年四川省统计建模省赛',
    e.year = 2027,
    e.owner_org_id = @province_org_id,
    e.level = 'PROVINCE',
    e.school_id = NULL,
    e.province_code = '510000',
    e.status = 1,
    e.visibility = 'PROVINCE',
    e.register_deadline = DATE_ADD(NOW(), INTERVAL 60 DAY),
    e.work_deadline = DATE_ADD(NOW(), INTERVAL 135 DAY),
    e.review_start = DATE_ADD(NOW(), INTERVAL 150 DAY),
    e.publish_start = DATE_ADD(NOW(), INTERVAL 165 DAY),
    e.publish_end = DATE_ADD(NOW(), INTERVAL 180 DAY),
    e.min_team_size = 3,
    e.max_team_size = 5,
    e.team_size_mode = 'RANGE',
    e.max_teams_per_teacher = 5,
    e.entry_mode = 'OPEN',
    e.cross_school_team_allowed = 0,
    e.updated_by = @admin_id
WHERE c.series_code = 'SERIES-STAT-MODEL'
  AND e.edition_name = '2026年四川省统计建模省赛';

UPDATE contest_edition e
JOIN contest c ON c.id = e.contest_id
SET e.edition_name = '2027年全国大学生统计建模总决赛',
    e.year = 2027,
    e.owner_org_id = @national_org_id,
    e.level = 'NATIONAL',
    e.school_id = NULL,
    e.province_code = NULL,
    e.status = 1,
    e.visibility = 'PUBLIC',
    e.register_deadline = DATE_ADD(NOW(), INTERVAL 70 DAY),
    e.work_deadline = DATE_ADD(NOW(), INTERVAL 145 DAY),
    e.review_start = DATE_ADD(NOW(), INTERVAL 160 DAY),
    e.publish_start = DATE_ADD(NOW(), INTERVAL 175 DAY),
    e.publish_end = DATE_ADD(NOW(), INTERVAL 190 DAY),
    e.entry_mode = 'OPEN',
    e.cross_school_team_allowed = 0,
    e.updated_by = @admin_id
WHERE c.series_code = 'SERIES-STAT-MODEL'
  AND e.edition_name = '2026年全国统计建模决赛';

UPDATE contest_edition e
JOIN contest c ON c.id = e.contest_id
SET e.edition_name = '2027年四川省软件设计大赛',
    e.year = 2027,
    e.owner_org_id = @province_org_id,
    e.level = 'PROVINCE',
    e.school_id = NULL,
    e.province_code = '510000',
    e.status = 1,
    e.visibility = 'PROVINCE',
    e.register_deadline = DATE_ADD(NOW(), INTERVAL 55 DAY),
    e.work_deadline = DATE_ADD(NOW(), INTERVAL 130 DAY),
    e.review_start = DATE_ADD(NOW(), INTERVAL 145 DAY),
    e.publish_start = DATE_ADD(NOW(), INTERVAL 160 DAY),
    e.publish_end = DATE_ADD(NOW(), INTERVAL 175 DAY),
    e.min_team_size = 3,
    e.max_team_size = 5,
    e.team_size_mode = 'RANGE',
    e.max_teams_per_teacher = 5,
    e.entry_mode = 'OPEN',
    e.cross_school_team_allowed = 0,
    e.updated_by = @admin_id
WHERE c.series_code = 'SERIES-SICHUAN-SOFT'
  AND e.edition_name = '2026年四川省软件设计赛';

-- 新增七个竞赛各配一个已发布且正在报名的届次。
INSERT INTO contest_edition
  (contest_id, owner_org_id, edition_name, year, level, school_id, province_code, status,
   register_deadline, work_deadline, review_start, publish_start, publish_end,
   min_team_size, max_team_size, team_size_mode, max_teams_per_teacher,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @school_a_id, '2027年数据分析与统计建模挑战赛', 2027, 'SCHOOL', @school_a_id, NULL, 1,
       DATE_ADD(NOW(), INTERVAL 40 DAY), DATE_ADD(NOW(), INTERVAL 115 DAY),
       DATE_ADD(NOW(), INTERVAL 130 DAY), DATE_ADD(NOW(), INTERVAL 145 DAY),
       DATE_ADD(NOW(), INTERVAL 160 DAY), 3, 5, 'RANGE', 5,
       'SCHOOL', 'OPEN', 0, @admin_id, @admin_id, 0
FROM contest c
WHERE c.series_code = 'DEMO-STAT-ANALYSIS-SCHOOL'
  AND NOT EXISTS (
    SELECT 1 FROM contest_edition e
    WHERE e.contest_id = c.id AND e.edition_name = '2027年数据分析与统计建模挑战赛' AND e.deleted = 0
  );

INSERT INTO contest_edition
  (contest_id, owner_org_id, edition_name, year, level, school_id, province_code, status,
   register_deadline, work_deadline, review_start, publish_start, publish_end,
   min_team_size, max_team_size, team_size_mode, max_teams_per_teacher,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @province_org_id, '2027年四川省大学生数学建模竞赛', 2027, 'PROVINCE', NULL, '510000', 1,
       DATE_ADD(NOW(), INTERVAL 55 DAY), DATE_ADD(NOW(), INTERVAL 130 DAY),
       DATE_ADD(NOW(), INTERVAL 145 DAY), DATE_ADD(NOW(), INTERVAL 160 DAY),
       DATE_ADD(NOW(), INTERVAL 175 DAY), 3, 5, 'RANGE', 5,
       'PROVINCE', 'OPEN', 0, @admin_id, @admin_id, 0
FROM contest c
WHERE c.series_code = 'DEMO-MATH-MODELING-PROVINCE'
  AND NOT EXISTS (
    SELECT 1 FROM contest_edition e
    WHERE e.contest_id = c.id AND e.edition_name = '2027年四川省大学生数学建模竞赛' AND e.deleted = 0
  );

INSERT INTO contest_edition
  (contest_id, owner_org_id, edition_name, year, level, school_id, province_code, status,
   register_deadline, work_deadline, review_start, publish_start, publish_end,
   min_team_size, max_team_size, team_size_mode, max_teams_per_teacher,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @national_org_id, '2027年全国大学生算法与程序设计竞赛', 2027, 'NATIONAL', NULL, NULL, 1,
       DATE_ADD(NOW(), INTERVAL 65 DAY), DATE_ADD(NOW(), INTERVAL 140 DAY),
       DATE_ADD(NOW(), INTERVAL 155 DAY), DATE_ADD(NOW(), INTERVAL 170 DAY),
       DATE_ADD(NOW(), INTERVAL 185 DAY), 3, 5, 'RANGE', 5,
       'PUBLIC', 'OPEN', 0, @admin_id, @admin_id, 0
FROM contest c
WHERE c.series_code = 'DEMO-ALGORITHM-PROGRAMMING'
  AND NOT EXISTS (
    SELECT 1 FROM contest_edition e
    WHERE e.contest_id = c.id AND e.edition_name = '2027年全国大学生算法与程序设计竞赛' AND e.deleted = 0
  );

INSERT INTO contest_edition
  (contest_id, owner_org_id, edition_name, year, level, school_id, province_code, status,
   register_deadline, work_deadline, review_start, publish_start, publish_end,
   min_team_size, max_team_size, team_size_mode, max_teams_per_teacher,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @national_org_id, '2027年全国大学生电子设计竞赛模拟赛', 2027, 'NATIONAL', NULL, NULL, 1,
       DATE_ADD(NOW(), INTERVAL 75 DAY), DATE_ADD(NOW(), INTERVAL 150 DAY),
       DATE_ADD(NOW(), INTERVAL 165 DAY), DATE_ADD(NOW(), INTERVAL 180 DAY),
       DATE_ADD(NOW(), INTERVAL 195 DAY), 3, 5, 'RANGE', 5,
       'PUBLIC', 'OPEN', 0, @admin_id, @admin_id, 0
FROM contest c
WHERE c.series_code = 'DEMO-ELECTRONIC-DESIGN-NATIONAL'
  AND NOT EXISTS (
    SELECT 1 FROM contest_edition e
    WHERE e.contest_id = c.id AND e.edition_name = '2027年全国大学生电子设计竞赛模拟赛' AND e.deleted = 0
  );

INSERT INTO contest_edition
  (contest_id, owner_org_id, edition_name, year, level, school_id, province_code, status,
   register_deadline, work_deadline, review_start, publish_start, publish_end,
   min_team_size, max_team_size, team_size_mode, max_teams_per_teacher,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @school_a_id, '2027年校园智能硬件与嵌入式设计赛', 2027, 'SCHOOL', @school_a_id, NULL, 1,
       DATE_ADD(NOW(), INTERVAL 38 DAY), DATE_ADD(NOW(), INTERVAL 113 DAY),
       DATE_ADD(NOW(), INTERVAL 128 DAY), DATE_ADD(NOW(), INTERVAL 143 DAY),
       DATE_ADD(NOW(), INTERVAL 158 DAY), 3, 5, 'RANGE', 5,
       'SCHOOL', 'OPEN', 0, @admin_id, @admin_id, 0
FROM contest c
WHERE c.series_code = 'DEMO-SMART-HARDWARE-SCHOOL'
  AND NOT EXISTS (
    SELECT 1 FROM contest_edition e
    WHERE e.contest_id = c.id AND e.edition_name = '2027年校园智能硬件与嵌入式设计赛' AND e.deleted = 0
  );

INSERT INTO contest_edition
  (contest_id, owner_org_id, edition_name, year, level, school_id, province_code, status,
   register_deadline, work_deadline, review_start, publish_start, publish_end,
   min_team_size, max_team_size, team_size_mode, max_teams_per_teacher,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @school_a_id, '2027年大学生创新创业项目挑战赛', 2027, 'SCHOOL', @school_a_id, NULL, 1,
       DATE_ADD(NOW(), INTERVAL 48 DAY), DATE_ADD(NOW(), INTERVAL 123 DAY),
       DATE_ADD(NOW(), INTERVAL 138 DAY), DATE_ADD(NOW(), INTERVAL 153 DAY),
       DATE_ADD(NOW(), INTERVAL 168 DAY), 3, 5, 'RANGE', 5,
       'SCHOOL', 'OPEN', 0, @admin_id, @admin_id, 0
FROM contest c
WHERE c.series_code = 'DEMO-INNOVATION-SCHOOL'
  AND NOT EXISTS (
    SELECT 1 FROM contest_edition e
    WHERE e.contest_id = c.id AND e.edition_name = '2027年大学生创新创业项目挑战赛' AND e.deleted = 0
  );

INSERT INTO contest_edition
  (contest_id, owner_org_id, edition_name, year, level, school_id, province_code, status,
   register_deadline, work_deadline, review_start, publish_start, publish_end,
   min_team_size, max_team_size, team_size_mode, max_teams_per_teacher,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @province_org_id, '2027年四川省数字创新与创业计划赛', 2027, 'PROVINCE', NULL, '510000', 1,
       DATE_ADD(NOW(), INTERVAL 58 DAY), DATE_ADD(NOW(), INTERVAL 133 DAY),
       DATE_ADD(NOW(), INTERVAL 148 DAY), DATE_ADD(NOW(), INTERVAL 163 DAY),
       DATE_ADD(NOW(), INTERVAL 178 DAY), 3, 5, 'RANGE', 5,
       'PROVINCE', 'OPEN', 0, @admin_id, @admin_id, 0
FROM contest c
WHERE c.series_code = 'DEMO-DIGITAL-INNOVATION-PROVINCE'
  AND NOT EXISTS (
    SELECT 1 FROM contest_edition e
    WHERE e.contest_id = c.id AND e.edition_name = '2027年四川省数字创新与创业计划赛' AND e.deleted = 0
  );

-- 新建的七个演示届次各生成一条隐藏默认赛道，保证赛道结构完整且可继续发布/报名。
INSERT INTO contest_track
  (edition_id, track_name, track_description, topic_mode, single_topic_title,
   single_topic_description, max_teams, occupied_count, status, is_default, visible,
   sort_order, created_by, updated_by, version)
SELECT e.id, CONCAT(LEFT(e.edition_name, 120), '-默认赛道'),
       '演示届次自动创建的隐藏默认赛道，无可见赛道时用于报名。',
       'SELF_PROPOSED', NULL, NULL, NULL, 0, 1, 1, 0, 0, @admin_id, @admin_id, 0
FROM contest_edition e
JOIN contest c ON c.id = e.contest_id
WHERE e.deleted = 0
  AND c.deleted = 0
  AND c.series_code IN (
    'DEMO-STAT-ANALYSIS-SCHOOL',
    'DEMO-MATH-MODELING-PROVINCE',
    'DEMO-ALGORITHM-PROGRAMMING',
    'DEMO-ELECTRONIC-DESIGN-NATIONAL',
    'DEMO-SMART-HARDWARE-SCHOOL',
    'DEMO-INNOVATION-SCHOOL',
    'DEMO-DIGITAL-INNOVATION-PROVINCE'
  )
  AND NOT EXISTS (
    SELECT 1 FROM contest_track t
    WHERE t.edition_id = e.id AND t.is_default = 1 AND t.deleted = 0
  );

-- 4. 完整演示链路：主届次 -> 赛道 -> 队伍 -> 已通过报名 -> 作品 -> 双人评分。
SET @main_edition_id = (
  SELECT e.id
  FROM contest_edition e
  JOIN contest c ON c.id = e.contest_id
  WHERE c.series_code = 'BIZ-CORE-DEMO-SERIES'
    AND e.edition_name = '2027年软件工程创新挑战赛（自拟项目组）'
    AND e.deleted = 0
  ORDER BY e.id LIMIT 1
);
SET @teacher_id = (
  SELECT id FROM sys_user WHERE username = 'teacher_demo' AND deleted = 0 ORDER BY id LIMIT 1
);
SET @reviewer_a_id = (
  SELECT id FROM sys_user WHERE username = 'reviewer_a' AND deleted = 0 ORDER BY id LIMIT 1
);
SET @reviewer_b_id = (
  SELECT id FROM sys_user WHERE username = 'reviewer_b' AND deleted = 0 ORDER BY id LIMIT 1
);
SET @student_a_id = (
  SELECT id FROM sys_user WHERE username = 'student_a' AND deleted = 0 ORDER BY id LIMIT 1
);
SET @student_c_id = (
  SELECT id FROM sys_user WHERE username = 'student_c' AND deleted = 0 ORDER BY id LIMIT 1
);
SET @student_d_id = (
  SELECT id FROM sys_user WHERE username = 'student_d' AND deleted = 0 ORDER BY id LIMIT 1
);

INSERT INTO contest_track
  (edition_id, track_name, track_description, topic_mode, single_topic_title,
   single_topic_description, max_teams, occupied_count, status, is_default, visible,
   sort_order, created_by, updated_by, version)
SELECT @main_edition_id, '软件工程自拟项目赛道',
       '队伍围绕校园真实场景自主选题，完成需求分析、系统设计、开发和展示。',
       'SELF_PROPOSED', NULL, NULL, 20, 1, 1, 0, 1, 10, @admin_id, @admin_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM contest_track
  WHERE edition_id = @main_edition_id
    AND track_name = '软件工程自拟项目赛道'
    AND deleted = 0
);

SET @track_id = (
  SELECT id FROM contest_track
  WHERE edition_id = @main_edition_id
    AND track_name = '软件工程自拟项目赛道'
    AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO edition_school_quota
  (edition_id, school_id, max_teams, used_teams, created_by, updated_by, version)
SELECT @main_edition_id, @school_a_id, 20, 1, @admin_id, @admin_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM edition_school_quota
  WHERE edition_id = @main_edition_id AND school_id = @school_a_id
);

INSERT INTO team
  (edition_id, team_name, team_code, leader_id, teacher_id, status, member_count,
   created_by, updated_by, version)
SELECT @main_edition_id, '星火软件队', 'DEMO2027001', @student_a_id, @teacher_id, 3, 3,
       @student_a_id, @student_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM team WHERE team_code = 'DEMO2027001'
);

SET @team_id = (
  SELECT id FROM team WHERE team_code = 'DEMO2027001' AND deleted = 0 ORDER BY id LIMIT 1
);

INSERT INTO team_member
  (team_id, edition_id, user_id, member_name, school_id, student_no, is_leader,
   status, created_by, updated_by, version)
SELECT @team_id, @main_edition_id, u.id, u.real_name, @school_a_id, u.student_no, 1,
       1, @student_a_id, @student_a_id, 0
FROM sys_user u
WHERE u.id = @student_a_id
  AND NOT EXISTS (
    SELECT 1 FROM team_member
    WHERE team_id = @team_id AND user_id = @student_a_id AND deleted = 0
  );

INSERT INTO team_member
  (team_id, edition_id, user_id, member_name, school_id, student_no, is_leader,
   status, created_by, updated_by, version)
SELECT @team_id, @main_edition_id, u.id, u.real_name, @school_a_id, u.student_no, 0,
       1, @student_a_id, @student_a_id, 0
FROM sys_user u
WHERE u.id = @student_c_id
  AND NOT EXISTS (
    SELECT 1 FROM team_member
    WHERE team_id = @team_id AND user_id = @student_c_id AND deleted = 0
  );

INSERT INTO team_member
  (team_id, edition_id, user_id, member_name, school_id, student_no, is_leader,
   status, created_by, updated_by, version)
SELECT @team_id, @main_edition_id, u.id, u.real_name, @school_a_id, u.student_no, 0,
       1, @student_a_id, @student_a_id, 0
FROM sys_user u
WHERE u.id = @student_d_id
  AND NOT EXISTS (
    SELECT 1 FROM team_member
    WHERE team_id = @team_id AND user_id = @student_d_id AND deleted = 0
  );

SET @member_a = (
  SELECT id FROM team_member
  WHERE team_id = @team_id AND user_id = @student_a_id AND deleted = 0 ORDER BY id LIMIT 1
);
SET @member_c = (
  SELECT id FROM team_member
  WHERE team_id = @team_id AND user_id = @student_c_id AND deleted = 0 ORDER BY id LIMIT 1
);
SET @member_d = (
  SELECT id FROM team_member
  WHERE team_id = @team_id AND user_id = @student_d_id AND deleted = 0 ORDER BY id LIMIT 1
);

SET @student_a_name = (
  SELECT real_name FROM sys_user WHERE id = @student_a_id
);
SET @student_c_name = (
  SELECT real_name FROM sys_user WHERE id = @student_c_id
);
SET @student_d_name = (
  SELECT real_name FROM sys_user WHERE id = @student_d_id
);
SET @student_a_no = (
  SELECT student_no FROM sys_user WHERE id = @student_a_id
);
SET @student_c_no = (
  SELECT student_no FROM sys_user WHERE id = @student_c_id
);
SET @student_d_no = (
  SELECT student_no FROM sys_user WHERE id = @student_d_id
);

SET @members_snapshot = JSON_ARRAY(
  JSON_OBJECT(
    'member_id', @member_a, 'user_id', @student_a_id,
    'member_name', @student_a_name, 'school_id', @school_a_id,
    'student_no', @student_a_no, 'is_leader', TRUE
  ),
  JSON_OBJECT(
    'member_id', @member_c, 'user_id', @student_c_id,
    'member_name', @student_c_name, 'school_id', @school_a_id,
    'student_no', @student_c_no, 'is_leader', FALSE
  ),
  JSON_OBJECT(
    'member_id', @member_d, 'user_id', @student_d_id,
    'member_name', @student_d_name, 'school_id', @school_a_id,
    'student_no', @student_d_no, 'is_leader', FALSE
  )
);

INSERT INTO team_registration
  (team_id, edition_id, round_no, status, remark, members_snapshot,
   eligibility_snapshot, quota_snapshot, quota_held, quota_school_id,
   track_id, track_name_snapshot, track_quota_limited_snapshot,
   track_max_teams_snapshot, track_quota_held, submitted_at, decided_at,
   admin_reviewed_by, created_by, updated_by, version)
SELECT @team_id, @main_edition_id, 1, 'APPROVED', '演示队伍已完成教师确认与管理员终审',
       @members_snapshot,
       JSON_OBJECT('eligible', TRUE, 'checked_at', DATE_FORMAT(NOW(), '%Y-%m-%d %H:%i:%s')),
       JSON_OBJECT('school_id', @school_a_id, 'max_teams', 20, 'used_teams', 1),
       1, @school_a_id, @track_id, '软件工程自拟项目赛道', 0, NULL, 0,
       NOW(), NOW(), @admin_id, @student_a_id, @admin_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM team_registration
  WHERE team_id = @team_id AND round_no = 1 AND deleted = 0
);

SET @registration_id = (
  SELECT id FROM team_registration
  WHERE team_id = @team_id AND round_no = 1 AND deleted = 0 ORDER BY id LIMIT 1
);

UPDATE team
SET current_registration_id = @registration_id,
    updated_by = @admin_id
WHERE id = @team_id;

UPDATE edition_school_quota
SET used_teams = GREATEST(used_teams, 1),
    updated_by = @admin_id
WHERE edition_id = @main_edition_id AND school_id = @school_a_id;

INSERT INTO team_teacher_application
  (registration_id, teacher_id, status, reason, applied_at, handled_at,
   created_by, updated_by, version)
SELECT @registration_id, @teacher_id, 'ACCEPTED', '同意指导该队伍',
       NOW(), NOW(), @student_a_id, @teacher_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM team_teacher_application
  WHERE registration_id = @registration_id AND teacher_id = @teacher_id AND deleted = 0
);

INSERT INTO edition_work_config
  (edition_id, material_version, material_frozen_at, rubric_version, rubric_frozen_at,
   created_by, updated_by)
SELECT @main_edition_id, 1, NOW(), 1, NOW(), @admin_id, @admin_id
WHERE NOT EXISTS (
  SELECT 1 FROM edition_work_config WHERE edition_id = @main_edition_id
);

SET @work_config_id = (
  SELECT id FROM edition_work_config WHERE edition_id = @main_edition_id ORDER BY id LIMIT 1
);

UPDATE edition_work_config
SET material_version = GREATEST(material_version, 1),
    material_frozen_at = COALESCE(material_frozen_at, NOW()),
    rubric_version = GREATEST(rubric_version, 1),
    rubric_frozen_at = COALESCE(rubric_frozen_at, NOW()),
    updated_by = @admin_id
WHERE id = @work_config_id;

INSERT INTO edition_work_material
  (config_id, material_name, material_type, material_mode, visibility, sort_no,
   max_length, created_by, updated_by, version)
SELECT @work_config_id, '项目说明链接', 'URL', 'REQUIRED', 'BLIND_REVIEW', 1,
       500, @admin_id, @admin_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM edition_work_material
  WHERE config_id = @work_config_id AND material_name = '项目说明链接' AND deleted = 0
);

INSERT INTO edition_work_material
  (config_id, material_name, material_type, material_mode, visibility, sort_no,
   max_length, created_by, updated_by, version)
SELECT @work_config_id, '演示视频链接', 'URL', 'OPTIONAL', 'BLIND_REVIEW', 2,
       500, @admin_id, @admin_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM edition_work_material
  WHERE config_id = @work_config_id AND material_name = '演示视频链接' AND deleted = 0
);

SET @material_project_id = (
  SELECT id FROM edition_work_material
  WHERE config_id = @work_config_id AND material_name = '项目说明链接' AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @material_video_id = (
  SELECT id FROM edition_work_material
  WHERE config_id = @work_config_id AND material_name = '演示视频链接' AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO work_submission
  (team_id, edition_id, registration_id, version_no, status, work_title, summary,
   track_id_snapshot, track_name_snapshot, topic_mode_snapshot,
   project_name, project_direction, project_description, tech_keywords, innovation_summary,
   submit_time, lock_time, created_by, updated_by, version)
SELECT @team_id, @main_edition_id, @registration_id, 1, 1, '校园竞赛协作与作品评审平台',
       '面向校园学科竞赛的组队、报名、作品提交和评审协作演示作品。',
       @track_id, '软件工程自拟项目赛道', 'SELF_PROPOSED',
       '校园竞赛协作平台', 'Web 应用与软件工程',
       '围绕学生组队、教师确认、管理员终审、作品版本和盲评流程构建完整协作闭环。',
       'Vue 3,Spring Boot,MySQL,Redis,Elasticsearch',
       '通过检索推荐、全流程状态追踪和可解释 AI 规则助手提升竞赛组织效率。',
       NOW(), NOW(), @student_a_id, @student_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM work_submission
  WHERE registration_id = @registration_id AND version_no = 1 AND deleted = 0
);

SET @submission_id = (
  SELECT id FROM work_submission
  WHERE registration_id = @registration_id AND version_no = 1 AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO work_submission_material
  (submission_id, edition_material_id, material_name_snapshot, material_type_snapshot,
   material_mode_snapshot, visibility_snapshot, sort_no_snapshot, url_value,
   created_by, updated_by, version)
SELECT @submission_id, @material_project_id, '项目说明链接', 'URL', 'REQUIRED',
       'BLIND_REVIEW', 1, 'https://example.edu/demo/campus-contest-overview',
       @student_a_id, @student_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM work_submission_material
  WHERE submission_id = @submission_id AND edition_material_id = @material_project_id AND deleted = 0
);

INSERT INTO work_submission_material
  (submission_id, edition_material_id, material_name_snapshot, material_type_snapshot,
   material_mode_snapshot, visibility_snapshot, sort_no_snapshot, url_value,
   created_by, updated_by, version)
SELECT @submission_id, @material_video_id, '演示视频链接', 'URL', 'OPTIONAL',
       'BLIND_REVIEW', 2, 'https://example.edu/demo/campus-contest-video',
       @student_a_id, @student_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM work_submission_material
  WHERE submission_id = @submission_id AND edition_material_id = @material_video_id AND deleted = 0
);

INSERT INTO review_rubric
  (edition_id, dimension_name, weight, score_range, description, sort_no,
   created_by, updated_by, version)
SELECT @main_edition_id, '项目完成度', 40.00, '0-100',
       '需求覆盖、功能完整性、运行稳定性和演示效果。', 1, @admin_id, @admin_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_rubric
  WHERE edition_id = @main_edition_id AND dimension_name = '项目完成度' AND deleted = 0
);

INSERT INTO review_rubric
  (edition_id, dimension_name, weight, score_range, description, sort_no,
   created_by, updated_by, version)
SELECT @main_edition_id, '技术创新性', 30.00, '0-100',
       '方案创新、技术深度、问题抽象和工程实践价值。', 2, @admin_id, @admin_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_rubric
  WHERE edition_id = @main_edition_id AND dimension_name = '技术创新性' AND deleted = 0
);

INSERT INTO review_rubric
  (edition_id, dimension_name, weight, score_range, description, sort_no,
   created_by, updated_by, version)
SELECT @main_edition_id, '工程规范与展示', 30.00, '0-100',
       '代码规范、文档质量、协作过程和答辩展示。', 3, @admin_id, @admin_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_rubric
  WHERE edition_id = @main_edition_id AND dimension_name = '工程规范与展示' AND deleted = 0
);

SET @rubric_completion_id = (
  SELECT id FROM review_rubric
  WHERE edition_id = @main_edition_id AND dimension_name = '项目完成度' AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @rubric_innovation_id = (
  SELECT id FROM review_rubric
  WHERE edition_id = @main_edition_id AND dimension_name = '技术创新性' AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @rubric_engineering_id = (
  SELECT id FROM review_rubric
  WHERE edition_id = @main_edition_id AND dimension_name = '工程规范与展示' AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO review_assignment
  (edition_id, submission_id, reviewer_id, status, total_score, comment, submitted_at,
   created_by, updated_by, version)
SELECT @main_edition_id, @submission_id, @reviewer_a_id, 3, 87.70,
       '功能闭环完整，技术方案清晰，演示材料充分。', NOW(), @admin_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_assignment
  WHERE submission_id = @submission_id AND reviewer_id = @reviewer_a_id AND deleted = 0
);

INSERT INTO review_assignment
  (edition_id, submission_id, reviewer_id, status, total_score, comment, submitted_at,
   created_by, updated_by, version)
SELECT @main_edition_id, @submission_id, @reviewer_b_id, 3, 82.00,
       '整体完成度良好，建议继续加强异常场景与性能验证。', NOW(), @admin_id, @reviewer_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_assignment
  WHERE submission_id = @submission_id AND reviewer_id = @reviewer_b_id AND deleted = 0
);

SET @assignment_a_id = (
  SELECT id FROM review_assignment
  WHERE submission_id = @submission_id AND reviewer_id = @reviewer_a_id AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @assignment_b_id = (
  SELECT id FROM review_assignment
  WHERE submission_id = @submission_id AND reviewer_id = @reviewer_b_id AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @assignment_a_id, @rubric_completion_id, '项目完成度', 40.00, 88.00,
       '主流程完整，状态流转清晰。', @reviewer_a_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score
  WHERE assignment_id = @assignment_a_id AND rubric_id = @rubric_completion_id AND deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @assignment_a_id, @rubric_innovation_id, '技术创新性', 30.00, 90.00,
       '检索、推荐与规则助手结合具有实践价值。', @reviewer_a_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score
  WHERE assignment_id = @assignment_a_id AND rubric_id = @rubric_innovation_id AND deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @assignment_a_id, @rubric_engineering_id, '工程规范与展示', 30.00, 85.00,
       '代码结构清晰，文档较完整。', @reviewer_a_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score
  WHERE assignment_id = @assignment_a_id AND rubric_id = @rubric_engineering_id AND deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @assignment_b_id, @rubric_completion_id, '项目完成度', 40.00, 82.00,
       '主要功能齐全，边界场景仍需补充。', @reviewer_b_id, @reviewer_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score
  WHERE assignment_id = @assignment_b_id AND rubric_id = @rubric_completion_id AND deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @assignment_b_id, @rubric_innovation_id, '技术创新性', 30.00, 84.00,
       '方案有特色，可进一步验证推荐效果。', @reviewer_b_id, @reviewer_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score
  WHERE assignment_id = @assignment_b_id AND rubric_id = @rubric_innovation_id AND deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @assignment_b_id, @rubric_engineering_id, '工程规范与展示', 30.00, 80.00,
       '工程组织规范，演示节奏可进一步优化。', @reviewer_b_id, @reviewer_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score
  WHERE assignment_id = @assignment_b_id AND rubric_id = @rubric_engineering_id AND deleted = 0
);

-- 5. 补充多身份、多状态演示数据，保证每个管理页面都有可讲解内容。
--    所有补充均以用户名、队伍编号、提交版本或业务唯一键判重，可重复执行。

CREATE TEMPORARY TABLE tmp_demo_extra_students (
  username VARCHAR(32) NOT NULL PRIMARY KEY,
  real_name VARCHAR(32) NOT NULL,
  student_no VARCHAR(20) NOT NULL,
  school_id BIGINT NOT NULL,
  verification_status VARCHAR(16) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO tmp_demo_extra_students
  (username, real_name, student_no, school_id, verification_status)
VALUES
  ('student_e', '演示学生 E', 'S20240004', @school_a_id, 'VERIFIED'),
  ('student_f', '演示学生 F', 'S20240005', @school_a_id, 'VERIFIED'),
  ('student_g', '演示学生 G', 'S20240006', @school_a_id, 'VERIFIED'),
  ('student_h', '演示学生 H', 'S20240007', @school_a_id, 'VERIFIED'),
  ('student_i', '演示学生 I', 'S20240008', @school_a_id, 'VERIFIED'),
  ('student_j', '演示学生 J', 'S20240009', @school_a_id, 'VERIFIED'),
  ('student_school_pending', '学校归属待审核学生', 'S20240011', @school_a_id, 'PENDING');

UPDATE sys_user
SET real_name = COALESCE(NULLIF(real_name, ''), '演示学生 B'),
    school_id = @school_a_id,
    school_verification_status = 'VERIFIED',
    school_reviewed_by = COALESCE(school_reviewed_by, @admin_id),
    school_reviewed_at = COALESCE(school_reviewed_at, NOW()),
    student_no = COALESCE(NULLIF(student_no, ''), 'S20240010'),
    college = COALESCE(college, '计算机学院'),
    major = COALESCE(major, '软件工程'),
    grade = COALESCE(grade, '2024'),
    updated_by = @admin_id
WHERE username = 'student_b' AND deleted = 0;

INSERT INTO sys_user
  (username, real_name, password_hash, email, student_no, school_id,
   school_verification_status, school_reviewed_by, school_reviewed_at, school_review_reason,
   college, major, grade, status, created_by, version)
SELECT s.username, s.real_name, anchor.password_hash, NULL, s.student_no, s.school_id,
       s.verification_status,
       CASE WHEN s.verification_status = 'VERIFIED' THEN @admin_id ELSE NULL END,
       CASE WHEN s.verification_status = 'VERIFIED' THEN NOW() ELSE NULL END,
       CASE WHEN s.verification_status = 'VERIFIED'
            THEN '答辩演示数据初始化'
            ELSE '等待管理员审核学校归属' END,
       '计算机学院', '软件工程', '2024', 1, @admin_id, 0
FROM tmp_demo_extra_students s
JOIN sys_user anchor ON anchor.username = 'student_a' AND anchor.deleted = 0
WHERE NOT EXISTS (
  SELECT 1 FROM sys_user u WHERE u.username = s.username AND u.deleted = 0
);

INSERT IGNORE INTO sys_user_role (user_id, role_id)
SELECT u.id, r.id
FROM sys_user u
JOIN sys_role r ON r.role_code = 'STUDENT' AND r.deleted = 0
WHERE u.username IN (
  'student_b', 'student_e', 'student_f', 'student_g',
  'student_h', 'student_i', 'student_j', 'student_school_pending'
)
  AND u.deleted = 0;

SET @student_b_id = (SELECT id FROM sys_user WHERE username = 'student_b' AND deleted = 0 LIMIT 1);
SET @student_e_id = (SELECT id FROM sys_user WHERE username = 'student_e' AND deleted = 0 LIMIT 1);
SET @student_f_id = (SELECT id FROM sys_user WHERE username = 'student_f' AND deleted = 0 LIMIT 1);
SET @student_g_id = (SELECT id FROM sys_user WHERE username = 'student_g' AND deleted = 0 LIMIT 1);
SET @student_h_id = (SELECT id FROM sys_user WHERE username = 'student_h' AND deleted = 0 LIMIT 1);
SET @student_i_id = (SELECT id FROM sys_user WHERE username = 'student_i' AND deleted = 0 LIMIT 1);
SET @student_j_id = (SELECT id FROM sys_user WHERE username = 'student_j' AND deleted = 0 LIMIT 1);

-- 单独的“评审中”演示届次：评分截止时间仍在未来，用于展示完成/评审中/待评审三态。
INSERT INTO contest_edition
  (contest_id, owner_org_id, edition_name, year, level, school_id, province_code, status,
   register_deadline, work_deadline, review_start, publish_start, publish_end,
   min_team_size, max_team_size, team_size_mode, max_teams_per_teacher,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @school_a_id, '2027年软件工程创新挑战赛（评审中演示届）', 2027,
       'SCHOOL', @school_a_id, NULL, 3,
       DATE_SUB(NOW(), INTERVAL 35 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY),
       DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_ADD(NOW(), INTERVAL 15 DAY),
       DATE_ADD(NOW(), INTERVAL 30 DAY),
       3, 5, 'RANGE', 5, 'SCHOOL', 'OPEN', 0, @admin_id, @admin_id, 0
FROM contest c
WHERE c.series_code = 'BIZ-CORE-DEMO-SERIES'
  AND c.deleted = 0
  AND NOT EXISTS (
    SELECT 1 FROM contest_edition e
    WHERE e.contest_id = c.id
      AND e.edition_name = '2027年软件工程创新挑战赛（评审中演示届）'
      AND e.deleted = 0
  );

SET @reviewing_edition_id = (
  SELECT e.id
  FROM contest_edition e
  JOIN contest c ON c.id = e.contest_id
  WHERE c.series_code = 'BIZ-CORE-DEMO-SERIES'
    AND e.edition_name = '2027年软件工程创新挑战赛（评审中演示届）'
    AND e.deleted = 0
  ORDER BY e.id LIMIT 1
);

CREATE TEMPORARY TABLE tmp_active_demo_editions (
  edition_id BIGINT NOT NULL PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT IGNORE INTO tmp_active_demo_editions (edition_id)
SELECT e.id
FROM contest_edition e
JOIN contest c ON c.id = e.contest_id AND c.deleted = 0
WHERE e.deleted = 0
  AND e.status IN (1, 2, 3, 4)
  AND c.series_code IN (
    'BIZ-CORE-DEMO-SERIES',
    'SERIES-STAT-MODEL',
    'SERIES-SICHUAN-SOFT',
    'DEMO-STAT-ANALYSIS-SCHOOL',
    'DEMO-MATH-MODELING-PROVINCE',
    'DEMO-ALGORITHM-PROGRAMMING',
    'DEMO-ELECTRONIC-DESIGN-NATIONAL',
    'DEMO-SMART-HARDWARE-SCHOOL',
    'DEMO-INNOVATION-SCHOOL',
    'DEMO-DIGITAL-INNOVATION-PROVINCE'
  );

-- 创新挑战赛保持“报名中”，并把截止时间放在三天后，让管理首页“最近 7 天报名截止”
-- 也有可演示的临近节点；尚未完成的待确认/待终审数据不会形成“已截止但未处理”的矛盾。
UPDATE contest_edition e
JOIN contest c ON c.id = e.contest_id
SET e.register_deadline = DATE_ADD(NOW(), INTERVAL 3 DAY),
    e.updated_by = @admin_id
WHERE c.series_code = 'DEMO-INNOVATION-SCHOOL'
  AND e.edition_name = '2027年大学生创新创业项目挑战赛'
  AND e.deleted = 0;

-- 每个活跃演示届都配置完整赛程节点，管理员进入“赛程节点”时不再出现空窗口。
-- 时间线与届次自身的报名、作品、评审和公示时间保持一致，避免答辩时被追问自相矛盾。
INSERT INTO contest_milestone
  (edition_id, node_type, node_name, start_time, end_time, enabled,
   created_by, updated_by, version)
SELECT x.edition_id, 'REGISTER_END', '报名材料准备',
       DATE_SUB(e.register_deadline, INTERVAL 7 DAY), e.register_deadline, 1,
       @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
JOIN contest_edition e ON e.id = x.edition_id
WHERE e.register_deadline IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM contest_milestone m
    WHERE m.edition_id = x.edition_id AND m.node_type = 'REGISTER_END' AND m.deleted = 0
  );

INSERT INTO contest_milestone
  (edition_id, node_type, node_name, start_time, end_time, enabled,
   created_by, updated_by, version)
SELECT x.edition_id, 'WORK_END', '作品开发与提交',
       e.register_deadline, e.work_deadline, 1,
       @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
JOIN contest_edition e ON e.id = x.edition_id
WHERE e.register_deadline IS NOT NULL AND e.work_deadline IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM contest_milestone m
    WHERE m.edition_id = x.edition_id AND m.node_type = 'WORK_END' AND m.deleted = 0
  );

INSERT INTO contest_milestone
  (edition_id, node_type, node_name, start_time, end_time, enabled,
   created_by, updated_by, version)
SELECT x.edition_id, 'REVIEW', '专家评审',
       e.review_start, e.publish_start, 1,
       @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
JOIN contest_edition e ON e.id = x.edition_id
WHERE e.review_start IS NOT NULL AND e.publish_start IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM contest_milestone m
    WHERE m.edition_id = x.edition_id AND m.node_type = 'REVIEW' AND m.deleted = 0
  );

INSERT INTO contest_milestone
  (edition_id, node_type, node_name, start_time, end_time, enabled,
   created_by, updated_by, version)
SELECT x.edition_id, 'PUBLISH', '成绩公示',
       e.publish_start, e.publish_end, 1,
       @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
JOIN contest_edition e ON e.id = x.edition_id
WHERE e.publish_start IS NOT NULL AND e.publish_end IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM contest_milestone m
    WHERE m.edition_id = x.edition_id AND m.node_type = 'PUBLISH' AND m.deleted = 0
  );

-- 重复执行演示种子时同步刷新节点时间，避免届次截止时间变化后旧节点仍停留在历史值。
UPDATE contest_milestone m
JOIN tmp_active_demo_editions x ON x.edition_id = m.edition_id
JOIN contest_edition e ON e.id = m.edition_id
SET m.start_time = CASE m.node_type
      WHEN 'REGISTER_END' THEN DATE_SUB(e.register_deadline, INTERVAL 7 DAY)
      WHEN 'WORK_END' THEN e.register_deadline
      WHEN 'REVIEW' THEN e.review_start
      WHEN 'PUBLISH' THEN e.publish_start
      ELSE m.start_time
    END,
    m.end_time = CASE m.node_type
      WHEN 'REGISTER_END' THEN e.register_deadline
      WHEN 'WORK_END' THEN e.work_deadline
      WHEN 'REVIEW' THEN e.publish_start
      WHEN 'PUBLISH' THEN e.publish_end
      ELSE m.end_time
    END,
    m.updated_by = @admin_id
WHERE m.deleted = 0;

SET @innovation_edition_id = (
  SELECT e.id
  FROM contest_edition e
  JOIN contest c ON c.id = e.contest_id
  WHERE c.series_code = 'DEMO-INNOVATION-SCHOOL'
    AND e.edition_name = '2027年大学生创新创业项目挑战赛'
    AND e.deleted = 0
  ORDER BY e.id LIMIT 1
);

-- 主演示届次使用与“已完成评审、已进入公示”一致的时间线。
UPDATE edition_work_config
SET material_frozen_at = COALESCE(material_frozen_at, DATE_SUB(NOW(), INTERVAL 65 DAY)),
    rubric_frozen_at = COALESCE(rubric_frozen_at, DATE_SUB(NOW(), INTERVAL 50 DAY)),
    updated_by = @admin_id
WHERE edition_id = @main_edition_id;

UPDATE team_registration
SET submitted_at = DATE_SUB(NOW(), INTERVAL 105 DAY),
    decided_at = DATE_SUB(NOW(), INTERVAL 102 DAY),
    updated_by = @admin_id
WHERE team_id = @team_id AND round_no = 1 AND deleted = 0;

UPDATE team_teacher_application
SET applied_at = DATE_SUB(NOW(), INTERVAL 104 DAY),
    handled_at = DATE_SUB(NOW(), INTERVAL 103 DAY),
    updated_by = @teacher_id
WHERE registration_id = @registration_id AND teacher_id = @teacher_id AND deleted = 0;

UPDATE work_submission
SET submit_time = DATE_SUB(NOW(), INTERVAL 65 DAY),
    lock_time = DATE_SUB(NOW(), INTERVAL 65 DAY)
WHERE id = @submission_id AND deleted = 0;

UPDATE review_assignment
SET submitted_at = DATE_SUB(NOW(), INTERVAL 15 DAY)
WHERE edition_id = @main_edition_id AND status = 3 AND deleted = 0;

-- 所有活跃演示届次至少有一个可见赛道，避免“赛道与赛题”页为空。
INSERT INTO contest_track
  (edition_id, track_name, track_description, topic_mode, single_topic_title,
   single_topic_description, max_teams, occupied_count, status, is_default, visible,
   sort_order, created_by, updated_by, version)
SELECT x.edition_id,
       CASE WHEN x.edition_id = @reviewing_edition_id
                THEN '软件工程评审演示赛道'
            WHEN c.series_code = 'DEMO-INNOVATION-SCHOOL'
            THEN '创新创业方案赛道'
            ELSE '公开演示赛道' END,
       '该赛道用于答辩演示，可选择自拟题目完成报名和作品提交。',
       'SELF_PROPOSED', NULL, NULL, 20, 0, 1, 0, 1, 10,
       @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
JOIN contest_edition e ON e.id = x.edition_id
JOIN contest c ON c.id = e.contest_id
WHERE NOT EXISTS (
  SELECT 1 FROM contest_track t
  WHERE t.edition_id = x.edition_id AND t.visible = 1 AND t.status = 1 AND t.deleted = 0
);

SET @reviewing_track_id = (
  SELECT id FROM contest_track
  WHERE edition_id = @reviewing_edition_id
    AND visible = 1 AND status = 1 AND deleted = 0
  ORDER BY sort_order, id LIMIT 1
);
SET @reviewing_track_name = (
  SELECT track_name FROM contest_track
  WHERE edition_id = @reviewing_edition_id
    AND visible = 1 AND status = 1 AND deleted = 0
  ORDER BY sort_order, id LIMIT 1
);

-- 所有活跃演示届次都有默认作品材料、评分维度和学校名额，不再出现配置空页。
INSERT INTO edition_work_config
  (edition_id, material_version, material_frozen_at, rubric_version, rubric_frozen_at,
   created_by, updated_by)
SELECT x.edition_id, 1, NULL, 1, NULL, @admin_id, @admin_id
FROM tmp_active_demo_editions x
WHERE NOT EXISTS (
  SELECT 1 FROM edition_work_config cfg WHERE cfg.edition_id = x.edition_id
);

INSERT INTO edition_work_material
  (config_id, material_name, material_type, material_mode, visibility, sort_no,
   max_length, created_by, updated_by, version)
SELECT cfg.id, '项目说明链接', 'URL', 'REQUIRED', 'BLIND_REVIEW', 1,
       500, @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
JOIN edition_work_config cfg ON cfg.edition_id = x.edition_id
WHERE NOT EXISTS (
  SELECT 1 FROM edition_work_material m
  WHERE m.config_id = cfg.id AND m.material_name = '项目说明链接' AND m.deleted = 0
);

INSERT INTO edition_work_material
  (config_id, material_name, material_type, material_mode, visibility, sort_no,
   max_length, created_by, updated_by, version)
SELECT cfg.id, '演示视频链接', 'URL', 'OPTIONAL', 'BLIND_REVIEW', 2,
       500, @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
JOIN edition_work_config cfg ON cfg.edition_id = x.edition_id
WHERE NOT EXISTS (
  SELECT 1 FROM edition_work_material m
  WHERE m.config_id = cfg.id AND m.material_name = '演示视频链接' AND m.deleted = 0
);

INSERT INTO edition_work_material
  (config_id, material_name, material_type, material_mode, visibility, sort_no,
   allowed_extensions, max_file_size_bytes, created_by, updated_by, version)
SELECT cfg.id, '项目文档', 'FILE', 'OPTIONAL', 'ADMIN_ONLY', 3,
       'pdf,doc,docx', 52428800, @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
JOIN edition_work_config cfg ON cfg.edition_id = x.edition_id
WHERE NOT EXISTS (
  SELECT 1 FROM edition_work_material m
  WHERE m.config_id = cfg.id AND m.material_name = '项目文档' AND m.deleted = 0
);

INSERT INTO review_rubric
  (edition_id, dimension_name, weight, score_range, description, sort_no,
   created_by, updated_by, version)
SELECT x.edition_id, '项目完成度', 40.00, '0-100',
       '需求覆盖、功能完整性、运行稳定性和演示效果。', 1, @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
WHERE NOT EXISTS (
  SELECT 1 FROM review_rubric r
  WHERE r.edition_id = x.edition_id AND r.dimension_name = '项目完成度' AND r.deleted = 0
);

INSERT INTO review_rubric
  (edition_id, dimension_name, weight, score_range, description, sort_no,
   created_by, updated_by, version)
SELECT x.edition_id, '技术创新性', 30.00, '0-100',
       '方案创新、技术深度、问题抽象和工程实践价值。', 2, @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
WHERE NOT EXISTS (
  SELECT 1 FROM review_rubric r
  WHERE r.edition_id = x.edition_id AND r.dimension_name = '技术创新性' AND r.deleted = 0
);

INSERT INTO review_rubric
  (edition_id, dimension_name, weight, score_range, description, sort_no,
   created_by, updated_by, version)
SELECT x.edition_id, '工程规范与展示', 30.00, '0-100',
       '代码规范、文档质量、协作过程和答辩展示。', 3, @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
WHERE NOT EXISTS (
  SELECT 1 FROM review_rubric r
  WHERE r.edition_id = x.edition_id AND r.dimension_name = '工程规范与展示' AND r.deleted = 0
);

SET @reviewing_rubric_completion_id = (
  SELECT id FROM review_rubric
  WHERE edition_id = @reviewing_edition_id
    AND dimension_name = '项目完成度' AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @reviewing_rubric_innovation_id = (
  SELECT id FROM review_rubric
  WHERE edition_id = @reviewing_edition_id
    AND dimension_name = '技术创新性' AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @reviewing_rubric_engineering_id = (
  SELECT id FROM review_rubric
  WHERE edition_id = @reviewing_edition_id
    AND dimension_name = '工程规范与展示' AND deleted = 0
  ORDER BY id LIMIT 1
);

-- 防御性修复：历史演示种子曾把主届次的维度 ID 写进评审中演示届的评分行。
-- 维度 ID 必须属于评分任务所在届次，否则任务列表会显示已评分，详情却匹配不到当前维度。
UPDATE review_score s
JOIN review_assignment a ON a.id = s.assignment_id AND a.deleted = 0
JOIN review_rubric r ON r.id = s.rubric_id AND r.deleted = 0
SET s.deleted = 1,
    s.deleted_at = COALESCE(s.deleted_at, NOW()),
    s.updated_by = @admin_id
WHERE a.edition_id = @reviewing_edition_id
  AND r.edition_id <> @reviewing_edition_id
  AND s.deleted = 0;

INSERT INTO edition_school_quota
  (edition_id, school_id, max_teams, used_teams, created_by, updated_by, version)
SELECT x.edition_id, @school_a_id, 20, 0, @admin_id, @admin_id, 0
FROM tmp_active_demo_editions x
WHERE NOT EXISTS (
  SELECT 1 FROM edition_school_quota q
  WHERE q.edition_id = x.edition_id AND q.school_id = @school_a_id AND q.deleted = 0
);

-- 评审中演示届已经产生作品和评委任务，必须与真实流程一样冻结材料和评分维度。
UPDATE edition_work_config
SET material_frozen_at = COALESCE(material_frozen_at, DATE_SUB(NOW(), INTERVAL 12 DAY)),
    rubric_frozen_at = COALESCE(rubric_frozen_at, DATE_SUB(NOW(), INTERVAL 5 DAY)),
    updated_by = @admin_id
WHERE edition_id = @reviewing_edition_id;

SET @reviewing_work_config_id = (
  SELECT id FROM edition_work_config
  WHERE edition_id = @reviewing_edition_id
  ORDER BY id LIMIT 1
);
SET @reviewing_material_project_id = (
  SELECT id FROM edition_work_material
  WHERE config_id = @reviewing_work_config_id
    AND material_name = '项目说明链接' AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @reviewing_material_video_id = (
  SELECT id FROM edition_work_material
  WHERE config_id = @reviewing_work_config_id
    AND material_name = '演示视频链接' AND deleted = 0
  ORDER BY id LIMIT 1
);

-- 评审中演示届新增“评审完成”“评审中”和“待评审”作品。
INSERT INTO team
  (edition_id, team_name, team_code, leader_id, teacher_id, status, member_count,
   created_by, updated_by, version)
SELECT @reviewing_edition_id, '智创算法队', 'DEMO2027002', @student_e_id, @teacher_id, 3, 3,
       @student_e_id, @admin_id, 0
WHERE NOT EXISTS (SELECT 1 FROM team WHERE team_code = 'DEMO2027002');

INSERT INTO team
  (edition_id, team_name, team_code, leader_id, teacher_id, status, member_count,
   created_by, updated_by, version)
SELECT @reviewing_edition_id, '未来系统队', 'DEMO2027003', @student_h_id, @teacher_id, 3, 3,
       @student_h_id, @admin_id, 0
WHERE NOT EXISTS (SELECT 1 FROM team WHERE team_code = 'DEMO2027003');

INSERT INTO team
  (edition_id, team_name, team_code, leader_id, teacher_id, status, member_count,
   created_by, updated_by, version)
SELECT @reviewing_edition_id, '评审示范队', 'DEMO2027007', @student_b_id, @teacher_id, 3, 3,
       @student_b_id, @admin_id, 0
WHERE NOT EXISTS (SELECT 1 FROM team WHERE team_code = 'DEMO2027007');

INSERT INTO team
  (edition_id, team_name, team_code, leader_id, teacher_id, status, member_count,
   created_by, updated_by, version)
SELECT @innovation_edition_id, '创新萌芽队', 'DEMO2027004', @student_b_id, NULL, 1, 3,
       @student_b_id, @student_b_id, 0
WHERE NOT EXISTS (SELECT 1 FROM team WHERE team_code = 'DEMO2027004');

INSERT INTO team
  (edition_id, team_name, team_code, leader_id, teacher_id, status, member_count,
   created_by, updated_by, version)
SELECT @innovation_edition_id, '数字未来队', 'DEMO2027005', @student_e_id, @teacher_id, 2, 3,
       @student_e_id, @teacher_id, 0
WHERE NOT EXISTS (SELECT 1 FROM team WHERE team_code = 'DEMO2027005');

INSERT INTO team
  (edition_id, team_name, team_code, leader_id, teacher_id, status, member_count,
   created_by, updated_by, version)
SELECT @innovation_edition_id, '青创实践队', 'DEMO2027006', @student_h_id, @teacher_id, 3, 3,
       @student_h_id, @admin_id, 0
WHERE NOT EXISTS (SELECT 1 FROM team WHERE team_code = 'DEMO2027006');

CREATE TEMPORARY TABLE tmp_demo_auto_teams (
  edition_id BIGINT NOT NULL PRIMARY KEY,
  team_code VARCHAR(16) NOT NULL UNIQUE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO tmp_demo_auto_teams (edition_id, team_code)
SELECT x.edition_id, CONCAT('DA', LPAD(x.edition_id, 8, '0'))
FROM tmp_active_demo_editions x
JOIN contest_edition e ON e.id = x.edition_id
WHERE x.edition_id NOT IN (@main_edition_id, @reviewing_edition_id, @innovation_edition_id)
  AND (e.school_id IS NULL OR e.school_id = @school_a_id);

INSERT INTO team
  (edition_id, team_name, team_code, leader_id, teacher_id, status, member_count,
   created_by, updated_by, version)
SELECT a.edition_id, CONCAT('演示队伍-', e.year, '-', a.edition_id), a.team_code,
       @student_b_id, @teacher_id, 3, 3, @student_b_id, @admin_id, 0
FROM tmp_demo_auto_teams a
JOIN contest_edition e ON e.id = a.edition_id
WHERE NOT EXISTS (
  SELECT 1 FROM team t
  WHERE t.team_code = a.team_code
     OR (t.edition_id = a.edition_id AND t.team_name = CONCAT('演示队伍-', e.year, '-', a.edition_id))
);

CREATE TEMPORARY TABLE tmp_demo_team_member_spec (
  team_code VARCHAR(16) NOT NULL,
  username VARCHAR(32) NOT NULL,
  is_leader TINYINT NOT NULL,
  PRIMARY KEY (team_code, username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO tmp_demo_team_member_spec (team_code, username, is_leader)
VALUES
  ('DEMO2027002', 'student_e', 1),
  ('DEMO2027002', 'student_f', 0),
  ('DEMO2027002', 'student_g', 0),
  ('DEMO2027003', 'student_h', 1),
  ('DEMO2027003', 'student_i', 0),
  ('DEMO2027003', 'student_j', 0),
  ('DEMO2027004', 'student_b', 1),
  ('DEMO2027004', 'student_c', 0),
  ('DEMO2027004', 'student_d', 0),
  ('DEMO2027005', 'student_e', 1),
  ('DEMO2027005', 'student_f', 0),
  ('DEMO2027005', 'student_g', 0),
  ('DEMO2027006', 'student_h', 1),
  ('DEMO2027006', 'student_i', 0),
  ('DEMO2027006', 'student_j', 0),
  ('DEMO2027007', 'student_b', 1),
  ('DEMO2027007', 'student_c', 0),
  ('DEMO2027007', 'student_d', 0);

INSERT INTO tmp_demo_team_member_spec (team_code, username, is_leader)
SELECT a.team_code, m.username, m.is_leader
FROM tmp_demo_auto_teams a
CROSS JOIN (
  SELECT 'student_b' AS username, 1 AS is_leader
  UNION ALL SELECT 'student_c', 0
  UNION ALL SELECT 'student_d', 0
) m;

INSERT INTO team_member
  (team_id, edition_id, user_id, member_name, school_id, student_no, is_leader,
   status, created_by, updated_by, version)
SELECT t.id, t.edition_id, u.id, u.real_name, COALESCE(u.school_id, @school_a_id),
       u.student_no, s.is_leader, 1, t.leader_id, t.leader_id, 0
FROM tmp_demo_team_member_spec s
JOIN team t ON t.team_code = s.team_code AND t.deleted = 0
JOIN sys_user u ON u.username = s.username AND u.deleted = 0
WHERE NOT EXISTS (
  SELECT 1 FROM team_member m
  WHERE m.team_id = t.id AND m.user_id = u.id AND m.deleted = 0
);

SET @team2_id = (SELECT id FROM team WHERE team_code = 'DEMO2027002' AND deleted = 0 LIMIT 1);
SET @team3_id = (SELECT id FROM team WHERE team_code = 'DEMO2027003' AND deleted = 0 LIMIT 1);
SET @team4_id = (SELECT id FROM team WHERE team_code = 'DEMO2027007' AND deleted = 0 LIMIT 1);
SET @innovation_pending_teacher_team_id = (
  SELECT id FROM team WHERE team_code = 'DEMO2027004' AND deleted = 0 LIMIT 1
);
SET @innovation_pending_admin_team_id = (
  SELECT id FROM team WHERE team_code = 'DEMO2027005' AND deleted = 0 LIMIT 1
);
SET @innovation_approved_team_id = (
  SELECT id FROM team WHERE team_code = 'DEMO2027006' AND deleted = 0 LIMIT 1
);

CREATE TEMPORARY TABLE tmp_demo_registration_spec (
  team_code VARCHAR(16) NOT NULL PRIMARY KEY,
  registration_status VARCHAR(16) NOT NULL,
  remark VARCHAR(500) NULL,
  submitted_at DATETIME NOT NULL,
  decided_at DATETIME NULL,
  admin_reviewed_by BIGINT NULL,
  application_status VARCHAR(16) NOT NULL,
  application_reason VARCHAR(500) NULL,
  application_applied_at DATETIME NOT NULL,
  application_handled_at DATETIME NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO tmp_demo_registration_spec
  (team_code, registration_status, remark, submitted_at, decided_at, admin_reviewed_by,
   application_status, application_reason, application_applied_at, application_handled_at)
VALUES
  ('DEMO2027002', 'APPROVED', '演示队伍已完成教师确认与管理员终审',
   DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 36 DAY), @admin_id,
   'ACCEPTED', '同意指导该队伍',
   DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 37 DAY)),
  ('DEMO2027003', 'APPROVED', '演示队伍已完成教师确认与管理员终审',
   DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 36 DAY), @admin_id,
   'ACCEPTED', '同意指导该队伍',
   DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 37 DAY)),
  ('DEMO2027004', 'PENDING_TEACHER', '学生已提交，等待指导教师确认',
   DATE_SUB(NOW(), INTERVAL 2 DAY), NULL, NULL,
   'PENDING', NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), NULL),
  ('DEMO2027005', 'PENDING_ADMIN', '教师已接受指导，等待管理员终审',
   DATE_SUB(NOW(), INTERVAL 4 DAY), NULL, NULL,
   'ACCEPTED', '同意指导该队伍',
   DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY)),
  ('DEMO2027006', 'APPROVED', '管理员已完成终审',
   DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY), @admin_id,
   'ACCEPTED', '同意指导该队伍',
   DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 7 DAY)),
  ('DEMO2027007', 'APPROVED', '评审中演示届的已完成作品队伍',
   DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 36 DAY), @admin_id,
   'ACCEPTED', '同意指导该队伍',
   DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 37 DAY));

INSERT INTO tmp_demo_registration_spec
  (team_code, registration_status, remark, submitted_at, decided_at, admin_reviewed_by,
   application_status, application_reason, application_applied_at, application_handled_at)
SELECT a.team_code, 'APPROVED', '自动演示队伍，已完成报名审核',
       DATE_SUB(NOW(), INTERVAL 110 DAY), DATE_SUB(NOW(), INTERVAL 100 DAY), @admin_id,
       'ACCEPTED', '同意指导该队伍',
       DATE_SUB(NOW(), INTERVAL 109 DAY), DATE_SUB(NOW(), INTERVAL 105 DAY)
FROM tmp_demo_auto_teams a;

INSERT INTO team_registration
  (team_id, edition_id, round_no, status, remark, members_snapshot,
   eligibility_snapshot, quota_snapshot, quota_held, quota_school_id,
   track_id, track_name_snapshot, track_quota_limited_snapshot,
   track_max_teams_snapshot, track_quota_held, submitted_at, decided_at,
   admin_reviewed_by, created_by, updated_by, version)
SELECT t.id, t.edition_id, 1, s.registration_status, s.remark,
       (
         SELECT JSON_ARRAYAGG(JSON_OBJECT(
           'member_id', m.id,
           'user_id', m.user_id,
           'member_name', m.member_name,
           'school_id', m.school_id,
           'student_no', m.student_no,
           'is_leader', (m.is_leader = 1)
         ))
         FROM team_member m
         WHERE m.team_id = t.id AND m.deleted = 0
       ),
       JSON_OBJECT('eligible', TRUE, 'checked_at', DATE_FORMAT(s.submitted_at, '%Y-%m-%d %H:%i:%s')),
       JSON_OBJECT('school_id', @school_a_id, 'max_teams', 20, 'used_teams', 0),
       1, @school_a_id, tr.id, tr.track_name, 0, tr.max_teams, 0,
       s.submitted_at, s.decided_at, s.admin_reviewed_by,
       t.leader_id,
       CASE WHEN s.registration_status = 'PENDING_TEACHER' THEN t.leader_id ELSE @admin_id END,
       0
FROM tmp_demo_registration_spec s
JOIN team t ON t.team_code = s.team_code AND t.deleted = 0
JOIN (
  SELECT edition_id, id, track_name, max_teams,
         ROW_NUMBER() OVER (
           PARTITION BY edition_id
           ORDER BY visible DESC, is_default ASC, sort_order ASC, id ASC
         ) AS rn
  FROM contest_track
  WHERE deleted = 0 AND status = 1
) tr ON tr.edition_id = t.edition_id AND tr.rn = 1
WHERE NOT EXISTS (
  SELECT 1 FROM team_registration r
  WHERE r.team_id = t.id AND r.round_no = 1 AND r.deleted = 0
);

UPDATE team t
JOIN tmp_demo_registration_spec s ON s.team_code = t.team_code
JOIN team_registration r
  ON r.team_id = t.id AND r.round_no = 1 AND r.deleted = 0
SET t.current_registration_id = r.id,
    t.updated_by = @admin_id
WHERE t.deleted = 0;

INSERT INTO team_teacher_application
  (registration_id, teacher_id, status, reason, applied_at, handled_at,
   created_by, updated_by, version)
SELECT r.id, @teacher_id, s.application_status, s.application_reason,
       s.application_applied_at, s.application_handled_at,
       t.leader_id,
       CASE WHEN s.application_status = 'PENDING' THEN NULL ELSE @teacher_id END,
       0
FROM tmp_demo_registration_spec s
JOIN team t ON t.team_code = s.team_code AND t.deleted = 0
JOIN team_registration r
  ON r.team_id = t.id AND r.round_no = 1 AND r.deleted = 0
WHERE NOT EXISTS (
  SELECT 1 FROM team_teacher_application a
  WHERE a.registration_id = r.id AND a.teacher_id = @teacher_id AND a.deleted = 0
);

UPDATE edition_school_quota q
JOIN (
  SELECT r.edition_id, COUNT(*) AS active_count
  FROM team_registration r
  WHERE r.deleted = 0
    AND r.status IN ('PENDING_TEACHER', 'PENDING_ADMIN', 'APPROVED')
  GROUP BY r.edition_id
) c ON c.edition_id = q.edition_id
SET q.used_teams = LEAST(COALESCE(q.max_teams, c.active_count), c.active_count),
    q.updated_by = @admin_id
WHERE q.school_id = @school_a_id
  AND q.deleted = 0
  AND q.edition_id IN (SELECT edition_id FROM tmp_active_demo_editions);

UPDATE contest_track tr
JOIN (
  SELECT r.edition_id, r.track_id, COUNT(*) AS occupied
  FROM team_registration r
  WHERE r.deleted = 0
    AND r.status IN ('PENDING_TEACHER', 'PENDING_ADMIN', 'APPROVED')
  GROUP BY r.edition_id, r.track_id
) c ON c.track_id = tr.id AND c.edition_id = tr.edition_id
SET tr.occupied_count = c.occupied
WHERE tr.edition_id IN (SELECT edition_id FROM tmp_active_demo_editions);

-- 主演示届同时准备有效资格和已撤销记录，保证“比赛资格名单”页的状态筛选也有内容。
INSERT INTO edition_entry_grant
  (target_edition_id, grant_type, leader_user_id, leader_name, school_id, student_no,
   source_edition_id, source_team_code, target_team_id, status, reason,
   created_by, updated_by, revoked_at, revoked_by, version)
SELECT @main_edition_id, 'QUALIFIED', u.id, u.real_name, @school_a_id, u.student_no,
       NULL, NULL, @team_id, 'ACTIVE', '主演示队伍已完成资格核验',
       @admin_id, @admin_id, NULL, NULL, 0
FROM sys_user u
WHERE u.id = @student_a_id
  AND NOT EXISTS (
    SELECT 1 FROM edition_entry_grant g
    WHERE g.target_edition_id = @main_edition_id
      AND g.school_id = @school_a_id
      AND g.student_no = u.student_no
      AND g.status = 'ACTIVE'
      AND g.deleted = 0
  );

INSERT INTO edition_entry_grant
  (target_edition_id, grant_type, leader_user_id, leader_name, school_id, student_no,
   source_edition_id, source_team_code, target_team_id, status, reason,
   created_by, updated_by, revoked_at, revoked_by, version)
SELECT @main_edition_id, 'INVITED', u.id, u.real_name, @school_a_id, u.student_no,
       NULL, NULL, NULL, 'ACTIVE', '受邀参加主演示届次',
       @admin_id, @admin_id, NULL, NULL, 0
FROM sys_user u
WHERE u.id = @student_e_id
  AND NOT EXISTS (
    SELECT 1 FROM edition_entry_grant g
    WHERE g.target_edition_id = @main_edition_id
      AND g.school_id = @school_a_id
      AND g.student_no = u.student_no
      AND g.status = 'ACTIVE'
      AND g.deleted = 0
  );

INSERT INTO edition_entry_grant
  (target_edition_id, grant_type, leader_user_id, leader_name, school_id, student_no,
   source_edition_id, source_team_code, target_team_id, status, reason,
   created_by, updated_by, revoked_at, revoked_by, version)
SELECT @main_edition_id, 'INVITED', u.id, u.real_name, @school_a_id, u.student_no,
       NULL, NULL, NULL, 'REVOKED', '演示资格撤销记录',
       @admin_id, @admin_id, DATE_SUB(NOW(), INTERVAL 1 DAY), @admin_id, 0
FROM sys_user u
WHERE u.id = @student_h_id
  AND NOT EXISTS (
    SELECT 1 FROM edition_entry_grant g
    WHERE g.target_edition_id = @main_edition_id
      AND g.school_id = @school_a_id
      AND g.student_no = u.student_no
      AND g.status = 'REVOKED'
      AND g.deleted = 0
  );

INSERT INTO work_submission
  (team_id, edition_id, registration_id, version_no, status, work_title, summary,
   track_id_snapshot, track_name_snapshot, topic_mode_snapshot,
   project_name, project_direction, project_description, tech_keywords, innovation_summary,
   submit_time, lock_time, created_by, updated_by, version)
SELECT @team2_id, @reviewing_edition_id, r.id, 1, 1, '智慧校园能耗分析平台',
       '面向校园建筑能耗监测与节能优化的数据分析作品。',
       @reviewing_track_id, @reviewing_track_name, 'SELF_PROPOSED',
       '智慧校园能耗分析平台', '数据分析与节能优化',
       '采集教室和实验室能耗数据，提供趋势分析、异常告警和节能建议。',
       'Vue 3,Spring Boot,Kafka,Elasticsearch',
       '结合实时行为事件与统计模型生成可解释的节能建议。',
       DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY),
       @student_e_id, @student_e_id, 0
FROM team_registration r
WHERE r.team_id = @team2_id AND r.round_no = 1 AND r.deleted = 0
  AND NOT EXISTS (
    SELECT 1 FROM work_submission w
    WHERE w.team_id = @team2_id AND w.version_no = 1 AND w.deleted = 0
  );

INSERT INTO work_submission
  (team_id, edition_id, registration_id, version_no, status, work_title, summary,
   track_id_snapshot, track_name_snapshot, topic_mode_snapshot,
   project_name, project_direction, project_description, tech_keywords, innovation_summary,
   submit_time, lock_time, created_by, updated_by, version)
SELECT @team3_id, @reviewing_edition_id, r.id, 1, 1, '基于知识图谱的竞赛推荐系统',
       '利用行为事件、竞赛分类和学生偏好实现可解释的竞赛推荐。',
       @reviewing_track_id, @reviewing_track_name, 'SELF_PROPOSED',
       '竞赛知识图谱推荐平台', '推荐系统与知识图谱',
       '构建竞赛、分类、技能和学生的关系图谱，输出带理由的推荐结果。',
       'Spring Boot,Flink,Redis,Neo4j',
       '将图关系与近期行为偏好结合，提高推荐解释性和冷启动效果。',
       DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY),
       @student_h_id, @student_h_id, 0
FROM team_registration r
WHERE r.team_id = @team3_id AND r.round_no = 1 AND r.deleted = 0
  AND NOT EXISTS (
    SELECT 1 FROM work_submission w
    WHERE w.team_id = @team3_id AND w.version_no = 1 AND w.deleted = 0
  );

INSERT INTO work_submission
  (team_id, edition_id, registration_id, version_no, status, work_title, summary,
   track_id_snapshot, track_name_snapshot, topic_mode_snapshot,
   project_name, project_direction, project_description, tech_keywords, innovation_summary,
   submit_time, lock_time, created_by, updated_by, version)
SELECT @team4_id, @reviewing_edition_id, r.id, 1, 1, '校园无障碍地图平台',
       '面向校园无障碍设施检索、路线规划与问题反馈的公共服务作品。',
       @reviewing_track_id, @reviewing_track_name, 'SELF_PROPOSED',
       '校园无障碍地图平台', '公共服务与地理信息',
       '整合无障碍入口、电梯、坡道和卫生间信息，提供路线规划与问题反馈功能。',
       'Vue 3,Spring Boot,MySQL,Elasticsearch',
       '以学生众包数据持续更新校园无障碍设施信息，提升校园服务可达性。',
       DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY),
       @student_b_id, @student_b_id, 0
FROM team_registration r
WHERE r.team_id = @team4_id AND r.round_no = 1 AND r.deleted = 0
  AND NOT EXISTS (
    SELECT 1 FROM work_submission w
    WHERE w.team_id = @team4_id AND w.version_no = 1 AND w.deleted = 0
  );

SET @work2_submission_id = (
  SELECT id FROM work_submission
  WHERE team_id = @team2_id AND version_no = 1 AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @work3_submission_id = (
  SELECT id FROM work_submission
  WHERE team_id = @team3_id AND version_no = 1 AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @work4_submission_id = (
  SELECT id FROM work_submission
  WHERE team_id = @team4_id AND version_no = 1 AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO work_submission_material
  (submission_id, edition_material_id, material_name_snapshot, material_type_snapshot,
   material_mode_snapshot, visibility_snapshot, sort_no_snapshot, url_value,
   created_by, updated_by, version)
SELECT @work2_submission_id, @reviewing_material_project_id, '项目说明链接', 'URL', 'REQUIRED',
       'BLIND_REVIEW', 1, 'https://example.edu/demo/energy-overview',
       @student_e_id, @student_e_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM work_submission_material m
  WHERE m.submission_id = @work2_submission_id
    AND m.edition_material_id = @reviewing_material_project_id AND m.deleted = 0
);

INSERT INTO work_submission_material
  (submission_id, edition_material_id, material_name_snapshot, material_type_snapshot,
   material_mode_snapshot, visibility_snapshot, sort_no_snapshot, url_value,
   created_by, updated_by, version)
SELECT @work2_submission_id, @reviewing_material_video_id, '演示视频链接', 'URL', 'OPTIONAL',
       'BLIND_REVIEW', 2, 'https://example.edu/demo/energy-video',
       @student_e_id, @student_e_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM work_submission_material m
  WHERE m.submission_id = @work2_submission_id
    AND m.edition_material_id = @reviewing_material_video_id AND m.deleted = 0
);

INSERT INTO work_submission_material
  (submission_id, edition_material_id, material_name_snapshot, material_type_snapshot,
   material_mode_snapshot, visibility_snapshot, sort_no_snapshot, url_value,
   created_by, updated_by, version)
SELECT @work3_submission_id, @reviewing_material_project_id, '项目说明链接', 'URL', 'REQUIRED',
       'BLIND_REVIEW', 1, 'https://example.edu/demo/graph-recommendation-overview',
       @student_h_id, @student_h_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM work_submission_material m
  WHERE m.submission_id = @work3_submission_id
    AND m.edition_material_id = @reviewing_material_project_id AND m.deleted = 0
);

INSERT INTO work_submission_material
  (submission_id, edition_material_id, material_name_snapshot, material_type_snapshot,
   material_mode_snapshot, visibility_snapshot, sort_no_snapshot, url_value,
   created_by, updated_by, version)
SELECT @work3_submission_id, @reviewing_material_video_id, '演示视频链接', 'URL', 'OPTIONAL',
       'BLIND_REVIEW', 2, 'https://example.edu/demo/graph-recommendation-video',
       @student_h_id, @student_h_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM work_submission_material m
  WHERE m.submission_id = @work3_submission_id
    AND m.edition_material_id = @reviewing_material_video_id AND m.deleted = 0
);

INSERT INTO work_submission_material
  (submission_id, edition_material_id, material_name_snapshot, material_type_snapshot,
   material_mode_snapshot, visibility_snapshot, sort_no_snapshot, url_value,
   created_by, updated_by, version)
SELECT @work4_submission_id, @reviewing_material_project_id, '项目说明链接', 'URL', 'REQUIRED',
       'BLIND_REVIEW', 1, 'https://example.edu/demo/accessibility-map-overview',
       @student_b_id, @student_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM work_submission_material m
  WHERE m.submission_id = @work4_submission_id
    AND m.edition_material_id = @reviewing_material_project_id AND m.deleted = 0
);

INSERT INTO work_submission_material
  (submission_id, edition_material_id, material_name_snapshot, material_type_snapshot,
   material_mode_snapshot, visibility_snapshot, sort_no_snapshot, url_value,
   created_by, updated_by, version)
SELECT @work4_submission_id, @reviewing_material_video_id, '演示视频链接', 'URL', 'OPTIONAL',
       'BLIND_REVIEW', 2, 'https://example.edu/demo/accessibility-map-video',
       @student_b_id, @student_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM work_submission_material m
  WHERE m.submission_id = @work4_submission_id
    AND m.edition_material_id = @reviewing_material_video_id AND m.deleted = 0
);

INSERT INTO review_assignment
  (edition_id, submission_id, reviewer_id, status, total_score, comment, submitted_at,
   created_by, updated_by, version)
SELECT @reviewing_edition_id, @work2_submission_id, @reviewer_a_id, 3, 85.10,
       '作品数据链路完整，分析过程和节能建议具有实际应用价值。',
       DATE_SUB(NOW(), INTERVAL 2 DAY), @admin_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_assignment a
  WHERE a.submission_id = @work2_submission_id
    AND a.reviewer_id = @reviewer_a_id AND a.deleted = 0
);

INSERT INTO review_assignment
  (edition_id, submission_id, reviewer_id, status, total_score, comment, submitted_at,
   created_by, updated_by, version)
SELECT @reviewing_edition_id, @work2_submission_id, @reviewer_b_id, 2, 34.40,
       '已保存项目完成度评分，正在补充技术和工程维度。', NULL,
       @admin_id, @reviewer_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_assignment a
  WHERE a.submission_id = @work2_submission_id
    AND a.reviewer_id = @reviewer_b_id AND a.deleted = 0
);

INSERT INTO review_assignment
  (edition_id, submission_id, reviewer_id, status, total_score, comment, submitted_at,
   created_by, updated_by, version)
SELECT @reviewing_edition_id, @work3_submission_id, @reviewer_a_id, 1, NULL, NULL, NULL,
       @admin_id, NULL, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_assignment a
  WHERE a.submission_id = @work3_submission_id
    AND a.reviewer_id = @reviewer_a_id AND a.deleted = 0
);

INSERT INTO review_assignment
  (edition_id, submission_id, reviewer_id, status, total_score, comment, submitted_at,
   created_by, updated_by, version)
SELECT @reviewing_edition_id, @work3_submission_id, @reviewer_b_id, 1, NULL, NULL, NULL,
       @admin_id, NULL, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_assignment a
  WHERE a.submission_id = @work3_submission_id
    AND a.reviewer_id = @reviewer_b_id AND a.deleted = 0
);

SET @work2_assignment_a_id = (
  SELECT id FROM review_assignment
  WHERE submission_id = @work2_submission_id
    AND reviewer_id = @reviewer_a_id AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @work2_assignment_b_id = (
  SELECT id FROM review_assignment
  WHERE submission_id = @work2_submission_id
    AND reviewer_id = @reviewer_b_id AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @work2_assignment_a_id, @reviewing_rubric_completion_id, '项目完成度', 40.00, 86.00,
       '功能覆盖完整，数据展示与分析流程清晰。', @reviewer_a_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score s
  WHERE s.assignment_id = @work2_assignment_a_id
    AND s.rubric_id = @reviewing_rubric_completion_id AND s.deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @work2_assignment_a_id, @reviewing_rubric_innovation_id, '技术创新性', 30.00, 84.00,
       '异常识别和节能建议具有较好的工程实践价值。', @reviewer_a_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score s
  WHERE s.assignment_id = @work2_assignment_a_id
    AND s.rubric_id = @reviewing_rubric_innovation_id AND s.deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @work2_assignment_a_id, @reviewing_rubric_engineering_id, '工程规范与展示', 30.00, 85.00,
       '结构清晰，建议继续完善性能压测与异常处理说明。', @reviewer_a_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score s
  WHERE s.assignment_id = @work2_assignment_a_id
    AND s.rubric_id = @reviewing_rubric_engineering_id AND s.deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @work2_assignment_b_id, @reviewing_rubric_completion_id, '项目完成度', 40.00, 86.00,
       '阶段性保存，后续维度尚未提交。', @reviewer_b_id, @reviewer_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score s
  WHERE s.assignment_id = @work2_assignment_b_id
    AND s.rubric_id = @reviewing_rubric_completion_id AND s.deleted = 0
);

INSERT INTO review_assignment
  (edition_id, submission_id, reviewer_id, status, total_score, comment, submitted_at,
   created_by, updated_by, version)
SELECT @reviewing_edition_id, @work4_submission_id, @reviewer_a_id, 3, 88.20,
       '无障碍数据覆盖完整，路线规划和反馈闭环清晰。',
       DATE_SUB(NOW(), INTERVAL 1 DAY), @admin_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_assignment a
  WHERE a.submission_id = @work4_submission_id
    AND a.reviewer_id = @reviewer_a_id AND a.deleted = 0
);

INSERT INTO review_assignment
  (edition_id, submission_id, reviewer_id, status, total_score, comment, submitted_at,
   created_by, updated_by, version)
SELECT @reviewing_edition_id, @work4_submission_id, @reviewer_b_id, 3, 86.20,
       '公共服务价值突出，建议补充更多真实场景验证。',
       DATE_SUB(NOW(), INTERVAL 1 DAY), @admin_id, @reviewer_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_assignment a
  WHERE a.submission_id = @work4_submission_id
    AND a.reviewer_id = @reviewer_b_id AND a.deleted = 0
);

SET @work4_assignment_a_id = (
  SELECT id FROM review_assignment
  WHERE submission_id = @work4_submission_id
    AND reviewer_id = @reviewer_a_id AND deleted = 0
  ORDER BY id LIMIT 1
);
SET @work4_assignment_b_id = (
  SELECT id FROM review_assignment
  WHERE submission_id = @work4_submission_id
    AND reviewer_id = @reviewer_b_id AND deleted = 0
  ORDER BY id LIMIT 1
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @work4_assignment_a_id, @reviewing_rubric_completion_id, '项目完成度', 40.00, 90.00,
       '核心功能完整，设施检索和反馈流程闭环。', @reviewer_a_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score s
  WHERE s.assignment_id = @work4_assignment_a_id
    AND s.rubric_id = @reviewing_rubric_completion_id AND s.deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @work4_assignment_a_id, @reviewing_rubric_innovation_id, '技术创新性', 30.00, 88.00,
       '众包更新与路线规划结合具有校园服务创新性。', @reviewer_a_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score s
  WHERE s.assignment_id = @work4_assignment_a_id
    AND s.rubric_id = @reviewing_rubric_innovation_id AND s.deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @work4_assignment_a_id, @reviewing_rubric_engineering_id, '工程规范与展示', 30.00, 86.00,
       '工程结构清晰，演示材料能够覆盖主要流程。', @reviewer_a_id, @reviewer_a_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score s
  WHERE s.assignment_id = @work4_assignment_a_id
    AND s.rubric_id = @reviewing_rubric_engineering_id AND s.deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @work4_assignment_b_id, @reviewing_rubric_completion_id, '项目完成度', 40.00, 88.00,
       '功能覆盖较完整，流程易于理解。', @reviewer_b_id, @reviewer_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score s
  WHERE s.assignment_id = @work4_assignment_b_id
    AND s.rubric_id = @reviewing_rubric_completion_id AND s.deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @work4_assignment_b_id, @reviewing_rubric_innovation_id, '技术创新性', 30.00, 86.00,
       '服务场景明确，后续可扩展实时无障碍路线。', @reviewer_b_id, @reviewer_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score s
  WHERE s.assignment_id = @work4_assignment_b_id
    AND s.rubric_id = @reviewing_rubric_innovation_id AND s.deleted = 0
);

INSERT INTO review_score
  (assignment_id, rubric_id, dimension_name, weight, score, comment,
   created_by, updated_by, version)
SELECT @work4_assignment_b_id, @reviewing_rubric_engineering_id, '工程规范与展示', 30.00, 84.00,
       '文档与代码规范良好，建议补充边界测试。', @reviewer_b_id, @reviewer_b_id, 0
WHERE NOT EXISTS (
  SELECT 1 FROM review_score s
  WHERE s.assignment_id = @work4_assignment_b_id
    AND s.rubric_id = @reviewing_rubric_engineering_id AND s.deleted = 0
);

DROP TEMPORARY TABLE IF EXISTS tmp_demo_registration_spec;
DROP TEMPORARY TABLE IF EXISTS tmp_demo_team_member_spec;
DROP TEMPORARY TABLE IF EXISTS tmp_demo_auto_teams;
DROP TEMPORARY TABLE IF EXISTS tmp_demo_extra_students;
DROP TEMPORARY TABLE IF EXISTS tmp_active_demo_editions;

