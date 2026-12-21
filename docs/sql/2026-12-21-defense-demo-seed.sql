-- 答辩演示数据（仅用于 INIT_DEMO_DATA=true 的隔离演示环境）
-- 目标：
--   1. 10 个带分类和完整简介的竞赛，支撑全文检索与分类推荐；
--   2. 已发布且正在报名的届次，支撑报名、推荐和状态展示；
--   3. 教师、评委和学生演示账号；
--   4. 一条已通过报名、已提交作品、已完成双人评分的完整演示链路。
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
    e.topic_mode = 'SELF_PROPOSED',
    e.topic_review_required = 0,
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
    e.topic_mode = 'SELF_PROPOSED',
    e.topic_review_required = 0,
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
    e.topic_mode = 'SELF_PROPOSED',
    e.topic_review_required = 0,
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
    e.topic_mode = 'SELF_PROPOSED',
    e.topic_review_required = 0,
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
    e.topic_mode = 'SELF_PROPOSED',
    e.topic_review_required = 0,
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
   topic_mode, topic_review_required, topic_allocation_mode, topic_change_limit,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @school_a_id, '2027年数据分析与统计建模挑战赛', 2027, 'SCHOOL', @school_a_id, NULL, 1,
       DATE_ADD(NOW(), INTERVAL 40 DAY), DATE_ADD(NOW(), INTERVAL 115 DAY),
       DATE_ADD(NOW(), INTERVAL 130 DAY), DATE_ADD(NOW(), INTERVAL 145 DAY),
       DATE_ADD(NOW(), INTERVAL 160 DAY), 3, 5, 'RANGE', 5,
       'SELF_PROPOSED', 0, 'REVIEW', 1, 'SCHOOL', 'OPEN', 0, @admin_id, @admin_id, 0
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
   topic_mode, topic_review_required, topic_allocation_mode, topic_change_limit,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @province_org_id, '2027年四川省大学生数学建模竞赛', 2027, 'PROVINCE', NULL, '510000', 1,
       DATE_ADD(NOW(), INTERVAL 55 DAY), DATE_ADD(NOW(), INTERVAL 130 DAY),
       DATE_ADD(NOW(), INTERVAL 145 DAY), DATE_ADD(NOW(), INTERVAL 160 DAY),
       DATE_ADD(NOW(), INTERVAL 175 DAY), 3, 5, 'RANGE', 5,
       'SELF_PROPOSED', 0, 'REVIEW', 1, 'PROVINCE', 'OPEN', 0, @admin_id, @admin_id, 0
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
   topic_mode, topic_review_required, topic_allocation_mode, topic_change_limit,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @national_org_id, '2027年全国大学生算法与程序设计竞赛', 2027, 'NATIONAL', NULL, NULL, 1,
       DATE_ADD(NOW(), INTERVAL 65 DAY), DATE_ADD(NOW(), INTERVAL 140 DAY),
       DATE_ADD(NOW(), INTERVAL 155 DAY), DATE_ADD(NOW(), INTERVAL 170 DAY),
       DATE_ADD(NOW(), INTERVAL 185 DAY), 3, 5, 'RANGE', 5,
       'SELF_PROPOSED', 0, 'REVIEW', 1, 'PUBLIC', 'OPEN', 0, @admin_id, @admin_id, 0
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
   topic_mode, topic_review_required, topic_allocation_mode, topic_change_limit,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @national_org_id, '2027年全国大学生电子设计竞赛模拟赛', 2027, 'NATIONAL', NULL, NULL, 1,
       DATE_ADD(NOW(), INTERVAL 75 DAY), DATE_ADD(NOW(), INTERVAL 150 DAY),
       DATE_ADD(NOW(), INTERVAL 165 DAY), DATE_ADD(NOW(), INTERVAL 180 DAY),
       DATE_ADD(NOW(), INTERVAL 195 DAY), 3, 5, 'RANGE', 5,
       'SELF_PROPOSED', 0, 'REVIEW', 1, 'PUBLIC', 'OPEN', 0, @admin_id, @admin_id, 0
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
   topic_mode, topic_review_required, topic_allocation_mode, topic_change_limit,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @school_a_id, '2027年校园智能硬件与嵌入式设计赛', 2027, 'SCHOOL', @school_a_id, NULL, 1,
       DATE_ADD(NOW(), INTERVAL 38 DAY), DATE_ADD(NOW(), INTERVAL 113 DAY),
       DATE_ADD(NOW(), INTERVAL 128 DAY), DATE_ADD(NOW(), INTERVAL 143 DAY),
       DATE_ADD(NOW(), INTERVAL 158 DAY), 3, 5, 'RANGE', 5,
       'SELF_PROPOSED', 0, 'REVIEW', 1, 'SCHOOL', 'OPEN', 0, @admin_id, @admin_id, 0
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
   topic_mode, topic_review_required, topic_allocation_mode, topic_change_limit,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @school_a_id, '2027年大学生创新创业项目挑战赛', 2027, 'SCHOOL', @school_a_id, NULL, 1,
       DATE_ADD(NOW(), INTERVAL 48 DAY), DATE_ADD(NOW(), INTERVAL 123 DAY),
       DATE_ADD(NOW(), INTERVAL 138 DAY), DATE_ADD(NOW(), INTERVAL 153 DAY),
       DATE_ADD(NOW(), INTERVAL 168 DAY), 3, 5, 'RANGE', 5,
       'SELF_PROPOSED', 0, 'REVIEW', 1, 'SCHOOL', 'OPEN', 0, @admin_id, @admin_id, 0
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
   topic_mode, topic_review_required, topic_allocation_mode, topic_change_limit,
   visibility, entry_mode, cross_school_team_allowed, created_by, updated_by, version)
SELECT c.id, @province_org_id, '2027年四川省数字创新与创业计划赛', 2027, 'PROVINCE', NULL, '510000', 1,
       DATE_ADD(NOW(), INTERVAL 58 DAY), DATE_ADD(NOW(), INTERVAL 133 DAY),
       DATE_ADD(NOW(), INTERVAL 148 DAY), DATE_ADD(NOW(), INTERVAL 163 DAY),
       DATE_ADD(NOW(), INTERVAL 178 DAY), 3, 5, 'RANGE', 5,
       'SELF_PROPOSED', 0, 'REVIEW', 1, 'PROVINCE', 'OPEN', 0, @admin_id, @admin_id, 0
FROM contest c
WHERE c.series_code = 'DEMO-DIGITAL-INNOVATION-PROVINCE'
  AND NOT EXISTS (
    SELECT 1 FROM contest_edition e
    WHERE e.contest_id = c.id AND e.edition_name = '2027年四川省数字创新与创业计划赛' AND e.deleted = 0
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

