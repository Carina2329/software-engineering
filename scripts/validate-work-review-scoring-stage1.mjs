import fs from 'node:fs'
import path from 'node:path'

const root = process.cwd()
const read = relativePath => fs.readFileSync(path.join(root, relativePath), 'utf8')
const assert = (condition, message) => {
  if (!condition) {
    throw new Error(message)
  }
}

const foundation = read('docs/sql/2026-12-10-work-review-scoring-foundation.sql')
const backfill = read('docs/sql/2026-12-10-work-review-scoring-backfill.sql')
const cleanup = read('docs/sql/2026-12-10-work-review-scoring-cleanup.sql')
const rollback = read('docs/sql/2026-12-10-work-review-scoring-rollback.sql')
const urlIntegrity = read('docs/sql/2026-12-19-work-review-scoring-legacy-url-integrity.sql')
const changelog = read('docs/business/business-core/CHANGELOG.md')
const openapiSource = read('docs/api/openapi-v1.json')
const openapi = JSON.parse(openapiSource)

for (const tableName of [
  'edition_work_config',
  'edition_work_material',
  'work_submission_material'
]) {
  assert(foundation.includes(`CREATE TABLE IF NOT EXISTS ${tableName}`), `foundation is missing ${tableName}`)
}

assert(
  foundation.includes('ADD COLUMN submission_material_id BIGINT DEFAULT NULL'),
  'foundation must add work_file.submission_material_id'
)
assert(
  foundation.includes('DROP INDEX uk_work_file_type'),
  'foundation must remove the single-file unique key'
)
assert(
  foundation.includes('MODIFY COLUMN submission_id BIGINT DEFAULT NULL'),
  'foundation must keep legacy submission_id nullable for mixed readers'
)
assert(
  foundation.includes('MODIFY COLUMN file_type TINYINT DEFAULT NULL'),
  'foundation must keep legacy file_type nullable for mixed readers'
)
assert(
  foundation.includes("material_type IN ('FILE', 'URL')"),
  'dynamic material type constraint is missing'
)
assert(
  foundation.includes("material_mode IN ('DISABLED', 'OPTIONAL', 'REQUIRED')"),
  'dynamic material mode constraint is missing'
)

for (const legacyName of ['作品主文件', '代码包', '演示视频', '代码仓库']) {
  assert(backfill.includes(legacyName), `backfill is missing legacy material ${legacyName}`)
}
assert(
  backfill.includes('MIN(ws.created_at)'),
  'backfill must use the earliest submission time for material_frozen_at'
)
assert(
  backfill.includes("NULLIF(TRIM(ws.demo_video_url), '')"),
  'backfill must preserve nullable demo video URLs'
)
assert(
  backfill.includes("NULLIF(TRIM(ws.git_repo_url), '')"),
  'backfill must preserve nullable Git repository URLs'
)
assert(
  backfill.includes('WHERE wf.file_type = 1'),
  'backfill must map legacy file_type=1 to the main material'
)
assert(
  backfill.includes('WHERE wf.file_type = 2'),
  'backfill must map legacy file_type=2 to the code archive'
)
assert(
  backfill.includes('uk_work_file_material_file'),
  'backfill must create the dynamic material file unique key'
)
assert(
  !backfill.includes('MODIFY COLUMN submission_material_id BIGINT NOT NULL'),
  'stage 1 backfill must keep submission_material_id nullable for old backend compatibility'
)
assert(
  backfill.includes('ON DUPLICATE KEY UPDATE config_id = edition_work_material.config_id'),
  'material backfill duplicate handling must be a true no-op'
)
assert(
  backfill.includes('WHERE existing.id IS NULL'),
  'snapshot backfill must remain idempotent'
)

assert(!/\bDELETE\s+FROM\b/i.test(cleanup), 'cleanup must not delete business rows')
assert(!/\bTRUNCATE\b/i.test(cleanup), 'cleanup must not truncate business tables')
assert(
  cleanup.includes("DROP TABLE edition_work_policy"),
  'cleanup must remove the legacy policy table'
)
assert(
  cleanup.includes('DROP COLUMN submission_id'),
  'cleanup must drop work_file.submission_id'
)
assert(
  cleanup.includes('DROP COLUMN file_type'),
  'cleanup must drop work_file.file_type'
)
assert(
  cleanup.includes('MODIFY COLUMN submission_material_id BIGINT NOT NULL'),
  'cleanup must tighten submission_material_id to NOT NULL'
)
assert(
  cleanup.includes('DROP COLUMN demo_video_url'),
  'cleanup must drop work_submission.demo_video_url'
)
assert(
  cleanup.includes('DROP COLUMN git_repo_url'),
  'cleanup must drop work_submission.git_repo_url'
)
assert(
  cleanup.includes('assert_work_review_cleanup_result'),
  'cleanup must verify the final schema after dropping legacy columns'
)
assert(
  cleanup.includes('work_review_scoring_cleanup_completed_without_business_row_deletion'),
  'cleanup completion marker is missing'
)
assert(
  cleanup.includes('2026-12-19-work-review-scoring-legacy-url-integrity.sql'),
  'cleanup instructions must require the independent legacy URL integrity check'
)

assert(!/\bDELETE\s+FROM\b/i.test(urlIntegrity), 'URL integrity check must be read-only')
assert(!/\bUPDATE\b/i.test(urlIntegrity), 'URL integrity check must not update business rows')
assert(
  urlIntegrity.includes('submission.demo_video_url')
  && urlIntegrity.includes('submission.git_repo_url'),
  'URL integrity check must cover both legacy URL fields'
)
assert(
  urlIntegrity.includes("snapshot.material_type_snapshot <> 'URL'")
  && urlIntegrity.includes('snapshot.sort_no_snapshot <> 3')
  && urlIntegrity.includes('snapshot.sort_no_snapshot <> 4'),
  'URL integrity check must verify URL snapshot type and material mapping'
)
assert(
  urlIntegrity.includes('BINARY COALESCE(TRIM(snapshot.url_value), \'\')'),
  'URL integrity check must compare normalized URL content case-sensitively'
)
assert(
  urlIntegrity.includes("SIGNAL SQLSTATE '45000'"),
  'URL integrity check must fail closed with SQLSTATE 45000'
)
assert(
  urlIntegrity.includes('work_review_scoring_legacy_url_integrity_passed'),
  'URL integrity check completion marker is missing'
)

assert(
  rollback.includes('work_submission_material contains new business rows'),
  'rollback must refuse to drop new snapshot business rows'
)
assert(
  rollback.includes('uk_work_file_type'),
  'rollback must restore the legacy work_file unique key'
)
assert(!/\bDELETE\s+FROM\b/i.test(rollback), 'rollback must not delete business rows')
assert(
  changelog.includes('2026-12-10 - 作品动态材料阶段 1 数据结构'),
  'changelog is missing the stage 1 entry'
)
assert(
  openapi.paths['/review-assignments'].post.description.includes('重复的 submission_id 必须拒绝'),
  'EP-056 must document duplicate submission_id rejection'
)
assert(
  openapiSource.includes(
    '        "description": "管理员按作品配置评委，不使用全局 submission_ids 与 reviewer_ids 笛卡尔积。'
  ),
  'EP-056 description indentation must remain standard JSON indentation'
)

console.log(
  JSON.stringify(
    {
      ok: true,
      tables: 3,
      legacy_materials: 4,
      cleanup_deletes_business_rows: false,
      rollback_deletes_business_rows: false,
      legacy_url_integrity_check: true
    },
    null,
    2
  )
)
