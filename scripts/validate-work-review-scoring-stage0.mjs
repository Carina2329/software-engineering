import fs from 'node:fs'
import path from 'node:path'

const root = process.cwd()
const openApiPath = path.join(root, 'docs/api/openapi-v1.json')
const summaryPath = path.join(root, 'docs/api/接口汇总.md')
const preflightPath = path.join(root, 'docs/sql/2026-12-09-work-review-scoring-preflight.sql')

const read = file => fs.readFileSync(file, 'utf8')
const assert = (condition, message) => {
  if (!condition) {
    throw new Error(message)
  }
}

const doc = JSON.parse(read(openApiPath))
const operations = []
for (const [endpointPath, item] of Object.entries(doc.paths)) {
  for (const [method, operation] of Object.entries(item)) {
    if (operation['x-endpoint-id']) {
      operations.push({
        method: method.toUpperCase(),
        path: endpointPath,
        operation
      })
    }
  }
}

assert(doc.info.version === '1.9.1', `unexpected OpenAPI version: ${doc.info.version}`)
assert(operations.length === 109, `expected 109 endpoints, got ${operations.length}`)
assert(doc['x-endpoint-count'] === 109, `unexpected endpoint count metadata: ${doc['x-endpoint-count']}`)

const endpointIds = operations.map(item => item.operation['x-endpoint-id'])
assert(new Set(endpointIds).size === endpointIds.length, 'endpoint IDs must be unique')

const endpoint = (id, method, endpointPath) => {
  const matches = operations.filter(
    item =>
      item.operation['x-endpoint-id'] === id &&
      item.method === method &&
      item.path === endpointPath
  )
  assert(matches.length === 1, `missing or duplicate ${id} ${method} ${endpointPath}`)
  return matches[0].operation
}

endpoint('EP-041', 'PUT', '/submissions/{submission_id}/materials/{submission_material_id}/files')
endpoint('EP-112', 'DELETE', '/submissions/{submission_id}/materials/{submission_material_id}/files/{file_id}')
endpoint('EP-109', 'GET', '/editions/{edition_id}/work-policy')
endpoint('EP-110', 'GET', '/editions/{edition_id}/work-policy/manage')
endpoint('EP-114', 'DELETE', '/rubrics/{rubric_id}')
endpoint('EP-115', 'GET', '/submissions/{submission_id}/available-reviewers')
endpoint('EP-116', 'POST', '/review-assignments/{assignment_id}/cancel')
endpoint('EP-117', 'GET', '/editions/{edition_id}/review-progress')
endpoint('EP-118', 'GET', '/search/contests/suggest')
endpoint('EP-119', 'GET', '/search/contests')

assert(!doc.paths['/submissions/{submission_id}/files/{file_type}'], 'legacy fixed-file path must be removed')
assert(!doc.paths['/search/contests/suggest']?.get?.operationId?.includes('109'), 'search suggest must not reuse EP-109')
assert(!doc.paths['/search/contests']?.get?.operationId?.includes('110'), 'search must not reuse EP-110')

const rubricDeleteParameters = doc.paths['/rubrics/{rubric_id}'].delete.parameters
assert(
  rubricDeleteParameters.some(parameter => parameter.name === 'rubric_version' && parameter.in === 'query'),
  'EP-114 must use query parameter rubric_version'
)
const rubricDeleteDescription = doc.paths['/rubrics/{rubric_id}'].delete.description
assert(
  rubricDeleteDescription.includes('不能删除最后一个有效维度'),
  'EP-114 must reject deleting the last active rubric'
)
assert(
  rubricDeleteDescription.includes('允许权重合计暂时小于 100.00'),
  'EP-114 must allow the unfrozen weight total to remain below 100'
)
const cancelBody =
  doc.paths['/review-assignments/{assignment_id}/cancel'].post.requestBody.content['application/json'].schema
assert(cancelBody.required.includes('cancel_reason'), 'EP-116 must require cancel_reason')
assert(cancelBody.properties.cancel_reason?.maxLength === 500, 'EP-116 cancel_reason maxLength must be 500')

const assignmentBody =
  doc.paths['/review-assignments'].post.requestBody.content['application/json'].schema
assert(
  JSON.stringify(assignmentBody.required) === JSON.stringify(['edition_id', 'items']),
  'EP-056 must use edition_id plus per-submission items'
)
assert(!assignmentBody.properties.submission_ids, 'EP-056 must not accept global submission_ids')
assert(!assignmentBody.properties.reviewer_ids, 'EP-056 must not accept global reviewer_ids')
assert(assignmentBody.properties.items?.maxItems === 100, 'EP-056 items must have maxItems=100')
assert(
  assignmentBody.properties.items?.items?.properties?.reviewer_ids?.maxItems === 3,
  'EP-056 reviewer_ids per submission must have maxItems=3'
)
assert(
  doc.paths['/review-assignments'].post.description.includes('重复的 submission_id 必须拒绝'),
  'EP-056 must reject duplicate submission_id values in items'
)

const reviewerDescription =
  doc.paths['/submissions/{submission_id}/available-reviewers'].get.description
for (const requiredText of [
  '本队队长',
  '本队当前指导教师',
  '学校与学号同时匹配任一成员快照',
  '历史遗留非空 team_member.user_id'
]) {
  assert(reviewerDescription.includes(requiredText), `EP-115 conflict description is missing ${requiredText}`)
}
assert(!reviewerDescription.includes('历史指导教师'), 'EP-115 must not permanently exclude historical teachers')

const createProperties =
  doc.paths['/teams/{team_id}/submissions'].post.requestBody.content['application/json'].schema.properties
assert(!('demo_video_url' in createProperties), 'EP-037 must not accept demo_video_url')
assert(!('git_repo_url' in createProperties), 'EP-037 must not accept git_repo_url')

const policyData = doc.components.schemas.EditionWorkPolicyResponse.properties.data
assert(policyData.required.includes('material_version'), 'work policy must expose material_version')
assert(policyData.required.includes('material_frozen_at'), 'work policy must expose material_frozen_at')
assert(policyData.required.includes('rubric_version'), 'work policy must expose rubric_version')
assert(policyData.required.includes('rubric_frozen_at'), 'work policy must expose rubric_frozen_at')
assert(policyData.properties.materials.maxItems === 20, 'work policy materials must have maxItems=20')

const rubricData = doc.paths['/editions/{edition_id}/rubrics'].get.responses['200'].content['application/json']
  .schema.properties.data
assert(rubricData.required.includes('rubric_version'), 'EP-052 must expose rubric_version')
assert(rubricData.required.includes('rubric_frozen_at'), 'EP-052 must expose rubric_frozen_at')
assert(rubricData.properties.items.maxItems === 10, 'rubric list must expose at most 10 dimensions')

const preflight = read(preflightPath)
for (const check of [
  'unsupported_work_file_type',
  'duplicate_file_type_mapping',
  'duplicate_file_mapping',
  'disabled_main_material_has_file',
  'disabled_demo_video_has_url',
  'submitted_missing_required_main_file',
  'duplicate_review_assignment',
  'review_score_out_of_range',
  'rubric_weight_total_invalid',
  'submitted_assignment_score_set_incomplete'
]) {
  assert(preflight.includes(`'${check}'`), `preflight is missing check ${check}`)
}
assert(preflight.includes("SIGNAL SQLSTATE '45000'"), 'preflight must fail closed with SQLSTATE 45000')
assert(
  preflight.includes("rr.score_range NOT IN ('0', '0-100')"),
  'preflight must accept legacy score_range=0 until migration'
)
assert(
  /'rubric_weight_total_invalid'[\s\S]*?AND EXISTS \([\s\S]*?WHERE ra\.edition_id = rr\.edition_id[\s\S]*?HAVING SUM\(rr\.weight\) <> 100\.00/.test(
    preflight
  ),
  'rubric weight total must only be enforced for editions with assignment history'
)

const summary = read(summaryPath)
assert(summary.includes('- 文档版本：1.9.1'), 'interface summary version must be 1.9.1')
assert(summary.includes('- 接口数量：109'), 'interface summary must declare 109 endpoints')
const summaryIds = [...summary.matchAll(/^\| (EP-\d{3}) \|/gm)].map(match => match[1])
assert(summaryIds.length === 109, `interface summary must contain 109 rows, got ${summaryIds.length}`)
assert(new Set(summaryIds).size === summaryIds.length, 'interface summary contains duplicate EP IDs')
assert(summary.includes('| EP-114 | DELETE | `/rubrics/{rubric_id}`'), 'summary is missing EP-114')
assert(summary.includes('| EP-115 | GET | `/submissions/{submission_id}/available-reviewers`'), 'summary is missing EP-115')
assert(summary.includes('| EP-116 | POST | `/review-assignments/{assignment_id}/cancel`'), 'summary is missing EP-116')
assert(summary.includes('| EP-117 | GET | `/editions/{edition_id}/review-progress`'), 'summary is missing EP-117')
assert(summary.includes('| EP-118 | GET | `/search/contests/suggest`'), 'summary is missing EP-118')
assert(summary.includes('| EP-119 | GET | `/search/contests`'), 'summary is missing EP-119')
assert(summary.includes('冻结前允许权重合计小于 100'), 'summary must document pre-freeze rubric weights')
assert(summary.includes('按作品逐项配置评委'), 'summary must document EP-056 per-submission assignment')

console.log(
  JSON.stringify(
    {
      ok: true,
      openapi_version: doc.info.version,
      endpoints: operations.length,
      unique_endpoint_ids: new Set(endpointIds).size,
      preflight_checks: 10
    },
    null,
    2
  )
)
