import fs from 'node:fs'
import path from 'node:path'

const root = process.cwd()
const read = p => fs.readFileSync(path.join(root, p), 'utf8')
const assert = (ok, message) => { if (!ok) throw new Error(message) }
const controller = read('backend/src/main/java/com/campus/contest/module/review/controller/ReviewController.java')
const service = read('backend/src/main/java/com/campus/contest/module/review/service/impl/ReviewManagementServiceImpl.java')
const dto = read('backend/src/main/java/com/campus/contest/module/review/dto/ReviewDtos.java')
const reviewerMapper = read('backend/src/main/java/com/campus/contest/module/review/mapper/AvailableReviewerMapper.java')
const changelog = read('docs/business/business-core/CHANGELOG.md')
const rollback = read('docs/sql/2026-12-10-work-review-stage3-rollback.sql')
const serviceTest = read('backend/src/test/java/com/campus/contest/module/review/ReviewManagementServiceImplTest.java')
const controllerTest = read('backend/src/test/java/com/campus/contest/module/review/ReviewControllerTest.java')

for (const pathValue of [
  '/editions/{edition_id}/rubrics',
  '/rubrics/{rubric_id}',
  '/review-assignments',
  '/submissions/{submission_id}/available-reviewers',
  '/review-assignments/{assignment_id}/cancel'
]) {
  assert(controller.includes(`\"${pathValue}\"`), `review controller is missing ${pathValue}`)
}
for (const token of [
  'normalizeAssignments',
  'getRubricFrozenAt',
  'submission_id 不能重复',
  '首次分配每件作品必须选择 2-3 名评委',
  '补分配只能增加 1 名评委',
  '权重合计必须为 100.00',
  'reviewerMapper.selectAvailable',
  'work_deadline < review_start < publish_start',
  'long effective = existing.stream().filter(r -> r.getStatus() != 4).count()',
  'config.getRubricVersion()',
  'row.getVersion() + 1',
  'reviewerMapper.selectAvailable',
  'created_at、updated_at、submitted_at、status',
  '"description", Objects.toString(request.getDescription(), "")',
  '"cancel_reason", Objects.toString(request.getCancelReason(), "")'
]) {
  assert(service.includes(token), `review service is missing ${token}`)
}
const configLockIndex = service.indexOf('lockConfig(snapshot.getEditionId())')
const rubricLockIndex = service.indexOf('selectByIdForUpdate(rubricId)', configLockIndex)
assert(configLockIndex >= 0, 'EP-114 must lock edition_work_config')
assert(rubricLockIndex > configLockIndex, 'EP-114 must lock config before the rubric row')
assert(dto.includes('List<@NotNull @Valid AssignmentItem> items'),
  'assignment items must use @Valid and reject null entries')
assert(dto.includes('@JsonProperty("reviewer_ids")'), 'reviewer_ids contract is missing')
assert(reviewerMapper.includes("r.role_code = 'REVIEWER'"), 'available reviewers must require REVIEWER role')
assert(reviewerMapper.includes('u.id <> t.leader_id'), 'leader conflict is missing')
assert(reviewerMapper.includes('t.teacher_id'), 'teacher conflict is missing')
assert(reviewerMapper.includes('tm.school_id = u.school_id'), 'member identity conflict is missing')
assert(changelog.includes('2026-12-10 - 评分维度与评审任务阶段 3 后端'), 'stage 3 changelog entry is missing')
assert(rollback.includes("SIGNAL SQLSTATE '45000'"),
  'stage 3 rollback must abort on historical conflicts')
assert(rollback.includes('review_assignment') && rollback.includes('review_score'),
  'stage 3 rollback safety check is incomplete')
assert(rollback.includes("m.perms LIKE 'review:%'"),
  'stage 3 rollback must remove review permissions')
assert(rollback.includes('uk_rubric_edition_name'),
  'stage 3 rollback must restore the legacy rubric index')
for (const testToken of [
  'deleteUsesConfigThenRowLocksAndIndependentVersions',
  'assignmentCreatesInitialTwoOrThreeReviewers',
  'supplementAllowsExactlyOneReviewer',
  'cancelledHistoryDoesNotCountAsEffectiveReviewer',
  'assignmentRejectsMissingReviewStart',
  'assignmentRejectsInvalidReviewTimeOrder',
  'updateIdempotencyFingerprintIncludesDescription',
  'cancelIdempotencyFingerprintIncludesReason'
]) {
  assert(serviceTest.includes(testToken), `review service test is missing ${testToken}`)
}
assert(controllerTest.includes('reviewer_ids 缺失由 Bean Validation 返回 400'),
  'assignment DTO validation test is missing')

console.log(JSON.stringify({
  ok: true,
  endpoints: ['EP-052', 'EP-053', 'EP-054', 'EP-055', 'EP-056', 'EP-114', 'EP-115', 'EP-116'],
  duplicate_submission_rejected: true,
  rubric_freeze_required: true,
  reviewer_conflicts: true,
  global_and_row_rubric_versions_separated: true,
  review_time_order_required: true,
  cancelled_assignments_not_effective: true,
  dto_container_validation: true,
  stage3_rollback_guarded: true
}, null, 2))
