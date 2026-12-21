-- 作品材料、盲评与评分迁移预检（MySQL 8.0）
-- 版本：1.0.0（2026-12-09）
-- 前置：已执行 2026-12-06-work-submission-foundation.sql
-- 用途：在执行 BIZ-WORK-REVIEW-SCORING-001 数据库迁移前核对旧固定材料、
--       URL、work_file 映射和已有评审数据。
-- 规则：本脚本只读业务数据，仅创建会话级临时表；
--       任一不安全条件都会列出明细并以 SQLSTATE 45000 中止。
--
-- 【大白话理解】这是正式动数据库结构前的“体检 + 门禁”，不是迁移本身。
-- 旧系统把作品材料写死在几个固定列里，新系统改成可配置的动态材料清单；在搬数据前，
-- 必须先确认旧数据没有会让搬迁丢失或歧义的情况（例如文件挂在错误报名、URL 冲突、
-- 评分权重不合法、已有评分无法对应到有效任务等）。发现风险不是自动修，而是把每个问题
-- 写进临时违规表并 STOP，交给人工核对；因为自动猜着修可能改变真实比赛材料。
--
-- 【执行链】2026-12-06 作品基座 → 本 preflight → foundation 建新表/新列 →
-- backfill 回填旧数据 → legacy-url-integrity 独立复核 URL → 最后 cleanup 才删旧结构。
-- SIGNAL SQLSTATE '45000' 是 MySQL 的用户自定义异常，作用相当于程序里 throw：
-- 让 mysql 客户端立即失败退出，后续 foundation 不会误跑。

SET NAMES utf8mb4;
SET time_zone = '+08:00';

DELIMITER //
DROP PROCEDURE IF EXISTS assert_work_review_scoring_preflight//
CREATE PROCEDURE assert_work_review_scoring_preflight()
BEGIN
  IF NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'contest_edition'
  ) OR NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'edition_work_policy'
  ) OR NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'work_submission'
  ) OR NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'work_file'
  ) OR NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'file'
  ) OR NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'review_rubric'
  ) OR NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'review_assignment'
  ) OR NOT EXISTS (
    SELECT 1
      FROM information_schema.tables
     WHERE table_schema = DATABASE()
       AND table_name = 'review_score'
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work review scoring preflight requires contest_edition, edition_work_policy, work_submission, work_file, file, review_rubric, review_assignment and review_score';
  END IF;

  IF EXISTS (
    SELECT 1
      FROM (
        SELECT 'edition_work_policy' AS table_name, 'main_material_mode' AS column_name
        UNION ALL SELECT 'edition_work_policy', 'code_archive_mode'
        UNION ALL SELECT 'edition_work_policy', 'demo_video_mode'
        UNION ALL SELECT 'edition_work_policy', 'git_repo_mode'
        UNION ALL SELECT 'work_submission', 'edition_id'
        UNION ALL SELECT 'work_submission', 'status'
        UNION ALL SELECT 'work_submission', 'deleted'
        UNION ALL SELECT 'work_submission', 'demo_video_url'
        UNION ALL SELECT 'work_submission', 'git_repo_url'
        UNION ALL SELECT 'work_file', 'submission_id'
        UNION ALL SELECT 'work_file', 'file_id'
        UNION ALL SELECT 'work_file', 'file_type'
        UNION ALL SELECT 'review_rubric', 'edition_id'
        UNION ALL SELECT 'review_rubric', 'weight'
        UNION ALL SELECT 'review_rubric', 'score_range'
        UNION ALL SELECT 'review_rubric', 'deleted'
        UNION ALL SELECT 'review_assignment', 'edition_id'
        UNION ALL SELECT 'review_assignment', 'submission_id'
        UNION ALL SELECT 'review_assignment', 'reviewer_id'
        UNION ALL SELECT 'review_assignment', 'status'
        UNION ALL SELECT 'review_assignment', 'deleted'
        UNION ALL SELECT 'review_score', 'assignment_id'
        UNION ALL SELECT 'review_score', 'rubric_id'
        UNION ALL SELECT 'review_score', 'score'
        UNION ALL SELECT 'review_score', 'deleted'
      ) required
      LEFT JOIN information_schema.columns actual
        ON actual.table_schema = DATABASE()
       AND actual.table_name = required.table_name
       AND actual.column_name = required.column_name
     WHERE actual.column_name IS NULL
     LIMIT 1
  ) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT =
        'work review scoring preflight found a missing required column; apply the documented foundations first';
  END IF;

  DROP TEMPORARY TABLE IF EXISTS work_review_scoring_preflight_violations;
  CREATE TEMPORARY TABLE work_review_scoring_preflight_violations (
    check_name VARCHAR(64) NOT NULL,
    object_table VARCHAR(64) NOT NULL,
    object_id VARCHAR(191) NOT NULL,
    details VARCHAR(500) NOT NULL
  ) ENGINE = InnoDB;

  -- 临时表只在当前数据库会话存在，脚本结束即消失；它只收集问题，不污染任何业务表。
  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'unsupported_work_file_type',
    'work_file',
    CAST(wf.id AS CHAR),
    CONCAT(
      'submission_id=', COALESCE(CAST(wf.submission_id AS CHAR), 'NULL'),
      ', file_type=', COALESCE(CAST(wf.file_type AS CHAR), 'NULL')
    )
  FROM work_file wf
  WHERE (
      wf.submission_id IS NOT NULL
      OR wf.file_type IS NOT NULL
    )
    AND (
      wf.submission_id IS NULL
      OR wf.file_type IS NULL
      OR wf.file_type NOT IN (1, 2)
    );

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'duplicate_file_type_mapping',
    'work_file',
    CONCAT(wf.submission_id, ':', wf.file_type),
    CONCAT('mapping_count=', COUNT(*))
  FROM work_file wf
  WHERE wf.submission_id IS NOT NULL
    AND wf.file_type IS NOT NULL
  GROUP BY wf.submission_id, wf.file_type
  HAVING COUNT(*) > 1;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'duplicate_file_mapping',
    'work_file',
    CONCAT(wf.submission_id, ':', wf.file_id),
    CONCAT('mapping_count=', COUNT(*))
  FROM work_file wf
  WHERE wf.submission_id IS NOT NULL
  GROUP BY wf.submission_id, wf.file_id
  HAVING COUNT(*) > 1;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'orphan_work_file_submission',
    'work_file',
    CAST(wf.id AS CHAR),
    CONCAT('submission_id=', wf.submission_id)
  FROM work_file wf
  LEFT JOIN work_submission ws ON ws.id = wf.submission_id
  WHERE wf.submission_id IS NOT NULL
    AND ws.id IS NULL;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'orphan_work_file_file',
    'work_file',
    CAST(wf.id AS CHAR),
    CONCAT('file_id=', wf.file_id)
  FROM work_file wf
  LEFT JOIN file f ON f.id = wf.file_id
  WHERE f.id IS NULL;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'deleted_file_still_mapped',
    'work_file',
    CAST(wf.id AS CHAR),
    CONCAT('submission_id=', wf.submission_id, ', file_id=', wf.file_id)
  FROM work_file wf
  JOIN file f ON f.id = wf.file_id
  WHERE f.deleted <> 0;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'submission_without_edition',
    'work_submission',
    CAST(ws.id AS CHAR),
    CONCAT('edition_id=', ws.edition_id)
  FROM work_submission ws
  LEFT JOIN contest_edition ce ON ce.id = ws.edition_id
  WHERE ce.id IS NULL;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'submission_without_work_policy',
    'work_submission',
    CAST(ws.id AS CHAR),
    CONCAT('edition_id=', ws.edition_id)
  FROM work_submission ws
  LEFT JOIN edition_work_policy p
    ON p.edition_id = ws.edition_id
  WHERE p.id IS NULL;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'disabled_main_material_has_file',
    'work_submission',
    CAST(ws.id AS CHAR),
    CONCAT('file_id=', wf.file_id)
  FROM work_submission ws
  JOIN edition_work_policy p ON p.edition_id = ws.edition_id
  JOIN work_file wf ON wf.submission_id = ws.id AND wf.file_type = 1
  JOIN file f ON f.id = wf.file_id AND f.deleted = 0
  WHERE p.main_material_mode = 'DISABLED';

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'disabled_code_archive_has_file',
    'work_submission',
    CAST(ws.id AS CHAR),
    CONCAT('file_id=', wf.file_id)
  FROM work_submission ws
  JOIN edition_work_policy p ON p.edition_id = ws.edition_id
  JOIN work_file wf ON wf.submission_id = ws.id AND wf.file_type = 2
  JOIN file f ON f.id = wf.file_id AND f.deleted = 0
  WHERE p.code_archive_mode = 'DISABLED';

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'disabled_demo_video_has_url',
    'work_submission',
    CAST(ws.id AS CHAR),
    'demo_video_url is not empty'
  FROM work_submission ws
  JOIN edition_work_policy p ON p.edition_id = ws.edition_id
  WHERE p.demo_video_mode = 'DISABLED'
    AND ws.demo_video_url IS NOT NULL
    AND TRIM(ws.demo_video_url) <> '';

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'disabled_git_repo_has_url',
    'work_submission',
    CAST(ws.id AS CHAR),
    'git_repo_url is not empty'
  FROM work_submission ws
  JOIN edition_work_policy p ON p.edition_id = ws.edition_id
  WHERE p.git_repo_mode = 'DISABLED'
    AND ws.git_repo_url IS NOT NULL
    AND TRIM(ws.git_repo_url) <> '';

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'submitted_missing_required_main_file',
    'work_submission',
    CAST(ws.id AS CHAR),
    'main_material_mode=REQUIRED but no active file mapping exists'
  FROM work_submission ws
  JOIN edition_work_policy p ON p.edition_id = ws.edition_id
  LEFT JOIN work_file wf
    ON wf.submission_id = ws.id
   AND wf.file_type = 1
  LEFT JOIN file f
    ON f.id = wf.file_id
   AND f.deleted = 0
  WHERE ws.deleted = 0
    AND ws.status = 1
    AND p.main_material_mode = 'REQUIRED'
  GROUP BY ws.id
  HAVING COUNT(f.id) = 0;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'submitted_missing_required_code_archive',
    'work_submission',
    CAST(ws.id AS CHAR),
    'code_archive_mode=REQUIRED but no active file mapping exists'
  FROM work_submission ws
  JOIN edition_work_policy p ON p.edition_id = ws.edition_id
  LEFT JOIN work_file wf
    ON wf.submission_id = ws.id
   AND wf.file_type = 2
  LEFT JOIN file f
    ON f.id = wf.file_id
   AND f.deleted = 0
  WHERE ws.deleted = 0
    AND ws.status = 1
    AND p.code_archive_mode = 'REQUIRED'
  GROUP BY ws.id
  HAVING COUNT(f.id) = 0;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'submitted_missing_required_demo_video',
    'work_submission',
    CAST(ws.id AS CHAR),
    'demo_video_mode=REQUIRED but demo_video_url is empty'
  FROM work_submission ws
  JOIN edition_work_policy p ON p.edition_id = ws.edition_id
  WHERE ws.deleted = 0
    AND ws.status = 1
    AND p.demo_video_mode = 'REQUIRED'
    AND (ws.demo_video_url IS NULL OR TRIM(ws.demo_video_url) = '');

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'submitted_missing_required_git_repo',
    'work_submission',
    CAST(ws.id AS CHAR),
    'git_repo_mode=REQUIRED but git_repo_url is empty'
  FROM work_submission ws
  JOIN edition_work_policy p ON p.edition_id = ws.edition_id
  WHERE ws.deleted = 0
    AND ws.status = 1
    AND p.git_repo_mode = 'REQUIRED'
    AND (ws.git_repo_url IS NULL OR TRIM(ws.git_repo_url) = '');

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'invalid_work_policy_mode',
    'edition_work_policy',
    CAST(p.id AS CHAR),
    CONCAT(
      'main=', p.main_material_mode,
      ', code=', p.code_archive_mode,
      ', video=', p.demo_video_mode,
      ', repo=', p.git_repo_mode
    )
  FROM edition_work_policy p
  WHERE p.main_material_mode NOT IN ('DISABLED', 'OPTIONAL', 'REQUIRED')
     OR p.code_archive_mode NOT IN ('DISABLED', 'OPTIONAL', 'REQUIRED')
     OR p.demo_video_mode NOT IN ('DISABLED', 'OPTIONAL', 'REQUIRED')
     OR p.git_repo_mode NOT IN ('DISABLED', 'OPTIONAL', 'REQUIRED');

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'duplicate_review_assignment',
    'review_assignment',
    CONCAT(ra.submission_id, ':', ra.reviewer_id),
    CONCAT('assignment_count=', COUNT(*))
  FROM review_assignment ra
  GROUP BY ra.submission_id, ra.reviewer_id
  HAVING COUNT(*) > 1;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'orphan_review_assignment_submission',
    'review_assignment',
    CAST(ra.id AS CHAR),
    CONCAT('submission_id=', ra.submission_id)
  FROM review_assignment ra
  LEFT JOIN work_submission ws ON ws.id = ra.submission_id
  WHERE ws.id IS NULL;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'review_assignment_edition_mismatch',
    'review_assignment',
    CAST(ra.id AS CHAR),
    CONCAT('assignment_edition_id=', ra.edition_id, ', submission_edition_id=', ws.edition_id)
  FROM review_assignment ra
  JOIN work_submission ws ON ws.id = ra.submission_id
  WHERE ra.edition_id <> ws.edition_id;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'invalid_review_assignment_status',
    'review_assignment',
    CAST(ra.id AS CHAR),
    CONCAT('status=', COALESCE(CAST(ra.status AS CHAR), 'NULL'))
  FROM review_assignment ra
  WHERE ra.status IS NULL
     OR ra.status NOT IN (1, 2, 3, 4);

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'submitted_assignment_without_submitted_at',
    'review_assignment',
    CAST(ra.id AS CHAR),
    'status=SUBMITTED but submitted_at is empty'
  FROM review_assignment ra
  WHERE ra.status = 3
    AND ra.submitted_at IS NULL;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'orphan_review_score_assignment',
    'review_score',
    CAST(rs.id AS CHAR),
    CONCAT('assignment_id=', rs.assignment_id)
  FROM review_score rs
  LEFT JOIN review_assignment ra ON ra.id = rs.assignment_id
  WHERE ra.id IS NULL;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'orphan_review_score_rubric',
    'review_score',
    CAST(rs.id AS CHAR),
    CONCAT('rubric_id=', rs.rubric_id)
  FROM review_score rs
  LEFT JOIN review_rubric rr ON rr.id = rs.rubric_id
  WHERE rr.id IS NULL;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'review_score_edition_mismatch',
    'review_score',
    CAST(rs.id AS CHAR),
    CONCAT('assignment_edition_id=', ra.edition_id, ', rubric_edition_id=', rr.edition_id)
  FROM review_score rs
  JOIN review_assignment ra ON ra.id = rs.assignment_id
  JOIN review_rubric rr ON rr.id = rs.rubric_id
  WHERE ra.edition_id <> rr.edition_id;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'review_score_out_of_range',
    'review_score',
    CAST(rs.id AS CHAR),
    CONCAT('score=', rs.score)
  FROM review_score rs
  WHERE rs.deleted = 0
    AND (rs.score < 0.00 OR rs.score > 100.00);

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'invalid_active_rubric',
    'review_rubric',
    CAST(rr.id AS CHAR),
    CONCAT('weight=', rr.weight, ', score_range=', rr.score_range, ', sort_no=', rr.sort_no)
  FROM review_rubric rr
  WHERE rr.deleted = 0
    AND (
      rr.weight <= 0.00
      OR rr.weight > 100.00
      OR rr.score_range NOT IN ('0', '0-100')
      OR rr.sort_no < 0
    );

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'too_many_active_rubrics',
    'review_rubric',
    CAST(rr.edition_id AS CHAR),
    CONCAT('active_rubric_count=', COUNT(*))
  FROM review_rubric rr
  WHERE rr.deleted = 0
  GROUP BY rr.edition_id
  HAVING COUNT(*) > 10;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'rubric_weight_total_invalid',
    'review_rubric',
    CAST(rr.edition_id AS CHAR),
    CONCAT('active_weight_total=', CAST(SUM(rr.weight) AS CHAR))
  FROM review_rubric rr
  WHERE rr.deleted = 0
    AND EXISTS (
      SELECT 1
        FROM review_assignment ra
       WHERE ra.edition_id = rr.edition_id
    )
  GROUP BY rr.edition_id
  HAVING SUM(rr.weight) <> 100.00;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'reviewed_edition_without_rubric',
    'review_assignment',
    CAST(ra.edition_id AS CHAR),
    CONCAT('assignment_count=', COUNT(*))
  FROM review_assignment ra
  LEFT JOIN review_rubric rr
    ON rr.edition_id = ra.edition_id
   AND rr.deleted = 0
  GROUP BY ra.edition_id
  HAVING COUNT(rr.id) = 0;

  INSERT INTO work_review_scoring_preflight_violations
  SELECT
    'submitted_assignment_score_set_incomplete',
    'review_assignment',
    CAST(ra.id AS CHAR),
    CONCAT(
      'active_score_count=', COUNT(DISTINCT CASE WHEN rr.id IS NOT NULL AND rs.id IS NOT NULL THEN rr.id END),
      ', active_rubric_count=', COUNT(DISTINCT rr.id)
    )
  FROM review_assignment ra
  LEFT JOIN review_rubric rr
    ON rr.edition_id = ra.edition_id
   AND rr.deleted = 0
  LEFT JOIN review_score rs
    ON rs.assignment_id = ra.id
   AND rs.rubric_id = rr.id
   AND rs.deleted = 0
  WHERE ra.status = 3
  GROUP BY ra.id
  HAVING COUNT(DISTINCT CASE WHEN rr.id IS NOT NULL AND rs.id IS NOT NULL THEN rr.id END)
       <> COUNT(DISTINCT rr.id);

  SET @work_review_violation_count = (
    SELECT COUNT(*) FROM work_review_scoring_preflight_violations
  );

  IF @work_review_violation_count > 0 THEN
    SELECT check_name, object_table, object_id, details
      FROM work_review_scoring_preflight_violations
     ORDER BY check_name, object_table, object_id;

    DROP TEMPORARY TABLE work_review_scoring_preflight_violations;

    SET @work_review_violation_message = CONCAT(
      'work review scoring preflight aborted with ',
      @work_review_violation_count,
      ' unsafe row(s); resolve the listed violations before migration'
    );
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = @work_review_violation_message;
  END IF;

  DROP TEMPORARY TABLE work_review_scoring_preflight_violations;
END//
DELIMITER ;

CALL assert_work_review_scoring_preflight();
DROP PROCEDURE assert_work_review_scoring_preflight;

SELECT 'work_review_scoring_preflight_passed' AS preflight_result;
