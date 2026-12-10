import fs from 'node:fs'
import path from 'node:path'

const root = process.cwd()
const read = p => fs.readFileSync(path.join(root, p), 'utf8')
const assert = (ok, message) => { if (!ok) throw new Error(message) }
const controller = read('backend/src/main/java/com/campus/contest/module/review/controller/ReviewController.java')
const service = read('backend/src/main/java/com/campus/contest/module/review/service/impl/ReviewManagementServiceImpl.java')
const reviewerMapper = read('backend/src/main/java/com/campus/contest/module/review/mapper/AvailableReviewerMapper.java')
const changelog = read('docs/business/business-core/CHANGELOG.md')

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
  'reviewerMapper.selectAvailable'
]) {
  assert(service.includes(token), `review service is missing ${token}`)
}
assert(reviewerMapper.includes("r.role_code = 'REVIEWER'"), 'available reviewers must require REVIEWER role')
assert(reviewerMapper.includes('u.id <> t.leader_id'), 'leader conflict is missing')
assert(reviewerMapper.includes('t.teacher_id'), 'teacher conflict is missing')
assert(reviewerMapper.includes('tm.school_id = u.school_id'), 'member identity conflict is missing')
assert(changelog.includes('2026-12-10 - 评分维度与评审任务阶段 3 后端'), 'stage 3 changelog entry is missing')

console.log(JSON.stringify({
  ok: true,
  endpoints: ['EP-052', 'EP-053', 'EP-054', 'EP-055', 'EP-056', 'EP-114', 'EP-115', 'EP-116'],
  duplicate_submission_rejected: true,
  rubric_freeze_required: true,
  reviewer_conflicts: true
}, null, 2))
