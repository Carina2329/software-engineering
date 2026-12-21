-- Deterministic search integration fixture.
-- Run only against a disposable database after the public baseline and dev seeds.

SET NAMES utf8mb4;
SET time_zone = '+08:00';

UPDATE contest
SET category = 'MATH_MODELING'
WHERE series_code = 'SERIES-STAT-MODEL'
  AND deleted = 0;

UPDATE contest
SET category = 'PROGRAMMING'
WHERE series_code = 'SERIES-SICHUAN-SOFT'
  AND deleted = 0;

UPDATE contest_edition
SET status = 1,
    visibility = 'SCHOOL'
WHERE edition_name = '2026年A大学统计建模校赛'
  AND deleted = 0;

UPDATE contest_edition
SET status = 2,
    visibility = 'SCHOOL'
WHERE edition_name = '2026年B大学统计建模校赛'
  AND deleted = 0;

UPDATE contest_edition
SET status = 3,
    visibility = 'PROVINCE'
WHERE edition_name = '2026年四川省统计建模省赛'
  AND deleted = 0;

UPDATE contest_edition
SET status = 4,
    visibility = 'PUBLIC'
WHERE edition_name = '2026年全国统计建模决赛'
  AND deleted = 0;

UPDATE contest_edition
SET status = 5,
    visibility = 'UNLISTED'
WHERE edition_name = '2026年四川省软件设计赛'
  AND deleted = 0;

SET @series_soft = (
    SELECT id
    FROM contest
    WHERE series_code = 'SERIES-SICHUAN-SOFT'
      AND deleted = 0
    LIMIT 1
);

SET @province_org = (
    SELECT id
    FROM organization
    WHERE org_code = 'SC-PROVINCE-ORG'
      AND deleted = 0
    LIMIT 1
);

INSERT INTO contest_edition
  (contest_id, owner_org_id, edition_name, year, level, school_id, province_code,
   status, register_deadline, work_deadline, review_start, publish_start, publish_end,
   min_team_size, max_team_size, team_size_mode, max_teams_per_teacher,
   topic_mode, topic_review_required, topic_allocation_mode, topic_change_limit,
   visibility, entry_mode, cross_school_team_allowed, created_by, version)
SELECT
   @series_soft, @province_org, '2026年四川省软件设计赛-权限草稿', 2026,
   'PROVINCE', NULL, '510000',
   0, DATE_ADD(NOW(), INTERVAL 30 DAY), DATE_ADD(NOW(), INTERVAL 60 DAY),
   DATE_ADD(NOW(), INTERVAL 65 DAY), DATE_ADD(NOW(), INTERVAL 70 DAY),
   DATE_ADD(NOW(), INTERVAL 75 DAY),
   3, 3, 'FIXED', 3, 'NO_TOPIC', 0, 'REVIEW', 0,
   'DRAFT', 'OPEN', 0, 0, 0
WHERE NOT EXISTS (
    SELECT 1
    FROM contest_edition
    WHERE owner_org_id = @province_org
      AND year = 2026
      AND edition_name = '2026年四川省软件设计赛-权限草稿'
      AND deleted = 0
);

SET @school_a = (
    SELECT id
    FROM organization
    WHERE org_code = 'SC-SCHOOL-A'
      AND deleted = 0
    LIMIT 1
);

INSERT INTO sys_user
  (username, real_name, password_hash, email, student_no, school_id,
   school_verification_status, school_reviewed_by, school_reviewed_at,
   school_review_reason, college, major, grade, status, created_by, version)
SELECT
   'search_reviewer', '全文检索评审测试用户', source.password_hash,
   'search_reviewer@example.edu', NULL, @school_a,
   'VERIFIED', 0, NOW(), 'search-sync 联调数据',
   '计算机学院', '软件工程', '2024', 1, 0, 0
FROM sys_user source
WHERE source.username = 'student_a'
  AND source.deleted = 0
  AND NOT EXISTS (
      SELECT 1 FROM sys_user WHERE username = 'search_reviewer' AND deleted = 0
  );

SET @unlisted_edition = (
    SELECT id
    FROM contest_edition
    WHERE edition_name = '2026年四川省软件设计赛'
      AND deleted = 0
    LIMIT 1
);

SET @reviewer_user = (
    SELECT id
    FROM sys_user
    WHERE username = 'search_reviewer'
      AND deleted = 0
    LIMIT 1
);

SET @reviewer_role = (
    SELECT id
    FROM sys_role
    WHERE role_code = 'REVIEWER'
      AND deleted = 0
    LIMIT 1
);

INSERT IGNORE INTO sys_user_role
  (user_id, role_id, scope_type, scope_id)
VALUES
  (@reviewer_user, @reviewer_role, 'EVENT', @unlisted_edition);

SELECT
    e.id AS edition_id,
    e.edition_name,
    e.status,
    e.visibility,
    e.school_id,
    e.province_code,
    c.category
FROM contest_edition e
JOIN contest c ON c.id = e.contest_id
WHERE e.deleted = 0
  AND c.deleted = 0
ORDER BY e.id;
