import fs from 'node:fs'
import path from 'node:path'

const root = process.cwd()
const read = relative => fs.readFileSync(path.join(root, relative), 'utf8')
const assert = (condition, message) => {
  if (!condition) throw new Error(message)
}

const controller = read(
  'backend/src/main/java/com/campus/contest/module/review/controller/ReviewController.java'
)
const service = read(
  'backend/src/main/java/com/campus/contest/module/review/service/impl/ReviewManagementServiceImpl.java'
)
const dto = read(
  'backend/src/main/java/com/campus/contest/module/review/dto/ReviewDtos.java'
)
const score = read(
  'backend/src/main/java/com/campus/contest/module/review/entity/ReviewScoreDO.java'
)
const scoreMapper = read(
  'backend/src/main/java/com/campus/contest/module/review/mapper/ReviewScoreMapper.java'
)
const vo = read(
  'backend/src/main/java/com/campus/contest/module/review/vo/ReviewVos.java'
)
const fileAccess = read(
  'backend/src/main/java/com/campus/contest/module/work/mapper/FileAccessScopeMapper.java'
)
const migration = read('docs/sql/2026-12-12-work-review-stage4.sql')
const rollback = read('docs/sql/2026-12-12-work-review-stage4-rollback.sql')
const mysqlTest = read(
  'backend/src/test/java/com/campus/contest/module/review/ReviewStage4MysqlTest.java'
)
const serviceTest = read(
  'backend/src/test/java/com/campus/contest/module/review/ReviewManagementServiceImplTest.java'
)
const changelog = read('docs/business/business-core/CHANGELOG.md')
const openapi = JSON.parse(read('docs/api/openapi-v1.json'))

for (const endpoint of [
  '"/review-assignments/{assignment_id}"',
  '"/review-assignments/{assignment_id}/scores"',
  '"/review-assignments/{assignment_id}/submit"',
  '"/editions/{edition_id}/review-progress"'
]) {
  assert(controller.includes(endpoint), `missing stage 4 endpoint ${endpoint}`)
}

for (const token of [
  'blindSubmission',
  'saveScores',
  'submitReview',
  'reviewProgress',
  'BLIND_REVIEW',
  'weightedTotal',
  'weightedTotalFromScores',
  'review:progress:view',
  'CANCELLED'
]) {
  const source = token.startsWith('review:') ? controller : service
  assert(source.includes(token), `stage 4 source is missing ${token}`)
}
assert(vo.includes('resultsReleased'), 'EP-117 progress response is missing resultsReleased')

assert(dto.includes('List<@NotNull @Valid ScoreItem> scores'),
  'EP-058 scores must reject null entries and cascade validation')
assert(dto.includes('class ReviewSubmitRequest'),
  'EP-059 request type is missing')
assert(score.includes('private String dimensionName'),
  'review_score dimension_name snapshot is missing')
assert(score.includes('private BigDecimal weight'),
  'review_score weight snapshot is missing')
assert(scoreMapper.includes('selectAllByAssignmentIdForUpdate'),
  'review_score must lock existing rows for replacement')

assert(fileAccess.includes("material.visibility_snapshot = 'BLIND_REVIEW'"),
  'file access must require BLIND_REVIEW')
assert(fileAccess.includes('ra.status <> 4'),
  'assigned file access must reject cancelled tasks')

assert(migration.includes('ADD COLUMN dimension_name'),
  'stage 4 migration is missing dimension snapshot')
assert(migration.includes('ADD COLUMN weight'),
  'stage 4 migration is missing weight snapshot')
assert(migration.includes('chk_review_score_range'),
  'stage 4 migration is missing score range check')
assert(migration.includes("SIGNAL SQLSTATE '45000'"),
  'stage 4 migration must abort when historical scores cannot be backfilled')
assert(rollback.includes("SIGNAL SQLSTATE '45000'"),
  'stage 4 rollback must reject non-empty score data')

for (const testToken of [
  'scoreSaveClearsAndSubmitCalculatesTotal',
  'progressExcludesCancelledAssignments',
  'fileAccessRequiresBlindReviewAndActiveAssignment'
]) {
  assert(mysqlTest.includes(testToken), `real MySQL test is missing ${testToken}`)
}
for (const unitToken of [
  'blindSubmissionOnlyReturnsBlindReviewMaterials',
  'saveScoresClearsOmittedDimensionAndSnapshotsFields',
  'submitCalculatesWeightedTotal',
  'progressHidesResultsUntilAllEffectiveAssignmentsSubmitted',
  'progressExcludesCancelledFromAverage'
]) {
  assert(serviceTest.includes(unitToken), `service test is missing ${unitToken}`)
}
assert(changelog.includes('评分、盲评与文件权限阶段 4 后端'),
  'stage 4 changelog entry is missing')

const rubricCreate = openapi.paths['/editions/{edition_id}/rubrics'].post
  .requestBody.content['application/json'].schema.properties.dimension_name
const rubricUpdate = openapi.paths['/rubrics/{rubric_id}'].patch
  .requestBody.content['application/json'].schema.properties.dimension_name
assert(rubricCreate.maxLength === 64, 'EP-053 dimension_name maxLength must be 64')
assert(rubricUpdate.maxLength === 64, 'EP-054 dimension_name maxLength must be 64')

console.log(JSON.stringify({
  ok: true,
  endpoints: ['EP-057', 'EP-058', 'EP-059', 'EP-117'],
  score_snapshots: ['dimension_name', 'weight'],
  blind_review_file_access: true,
  cancelled_excluded_from_results: true,
  real_mysql_test_defined: true
}, null, 2))
