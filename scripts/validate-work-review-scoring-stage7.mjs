import fs from 'node:fs'
import path from 'node:path'
import { CURRENT_CONTRACT_BASELINE } from './current-contract-baseline.mjs'

const root = process.cwd()
const read = relativePath => fs.readFileSync(path.join(root, relativePath), 'utf8')
const exists = relativePath => fs.existsSync(path.join(root, relativePath))
const assert = (condition, message) => {
  if (!condition) {
    throw new Error(message)
  }
}

for (const removed of [
  'backend/src/main/java/com/campus/contest/module/work/entity/EditionWorkPolicyDO.java',
  'backend/src/main/java/com/campus/contest/module/work/mapper/EditionWorkPolicyMapper.java',
  'backend/src/main/java/com/campus/contest/module/work/enums/WorkFileType.java',
  'frontend/src/components/contest/WorkMaterialPolicyEditor.vue',
]) {
  assert(!exists(removed), `legacy artifact must be removed: ${removed}`)
}

const workFile = read('backend/src/main/java/com/campus/contest/module/work/entity/WorkFileDO.java')
const workSubmission = read('backend/src/main/java/com/campus/contest/module/work/entity/WorkSubmissionDO.java')
assert(!/\bsubmissionId\b/.test(workFile), 'WorkFileDO.submissionId must be removed')
assert(!/\bfileType\b/.test(workFile), 'WorkFileDO.fileType must be removed')
assert(workFile.includes('submissionMaterialId'), 'WorkFileDO must keep submissionMaterialId')
assert(!workSubmission.includes('demoVideoUrl') && !workSubmission.includes('gitRepoUrl'), 'legacy URL fields remain on WorkSubmissionDO')

const contestApi = read('frontend/src/api/contest.ts')
assert(!contestApi.includes('getEditionWorkPolicyForManage'), 'legacy manage policy API client remains')
assert(!contestApi.includes('updateEditionWorkPolicy'), 'legacy update policy API client remains')

const contestTypes = read('frontend/src/types/contest.ts')
assert(!contestTypes.includes('interface EditionWorkPolicy'), 'legacy EditionWorkPolicy type remains')
assert(!contestTypes.includes('interface EditionWorkPolicyUpdateRequest'), 'legacy policy update type remains')
assert(!contestTypes.includes('WORK_MATERIAL_MODE_OPTIONS'), 'legacy contest material mode options remain')
assert(contestTypes.includes('export type WorkMaterialMode'), 'shared WorkMaterialMode type must be preserved')

const workTypes = read('frontend/src/types/work.ts')
assert(workTypes.includes("WorkMaterialMode } from './contest'"), 'types/work.ts must keep its WorkMaterialMode import')
const reviewTypes = read('frontend/src/types/review.ts')
const reviewApi = read('frontend/src/api/review.ts')
assert(reviewTypes.includes('WORK_MATERIAL_MODE_OPTIONS'), 'dynamic review material options must be preserved')
assert(reviewTypes.includes('interface EditionWorkPolicyConfig'), 'dynamic material config type must be preserved')
assert(reviewApi.includes('getEditionWorkPolicyConfig'), 'dynamic material read API must be preserved')
assert(reviewApi.includes('saveEditionWorkPolicyConfig'), 'dynamic material save API must be preserved')

for (const preserved of [
  'backend/src/main/java/com/campus/contest/module/work/controller/EditionWorkPolicyController.java',
  'backend/src/main/java/com/campus/contest/module/work/service/EditionWorkPolicyService.java',
  'backend/src/main/java/com/campus/contest/module/work/service/impl/EditionWorkPolicyServiceImpl.java',
  'frontend/src/views/admin/EditionMaterialsPanel.vue',
  'frontend/src/views/admin/EditionRubricsPanel.vue',
]) {
  assert(exists(preserved), `active dynamic-material implementation must be preserved: ${preserved}`)
}
const policyService = read(
  'backend/src/main/java/com/campus/contest/module/work/service/impl/EditionWorkPolicyServiceImpl.java',
)
assert(
  policyService.includes('EditionWorkConfigMapper') && policyService.includes('EditionWorkMaterialMapper'),
  'current policy service must keep using dynamic material tables',
)

const openapi = JSON.parse(read('docs/api/openapi-v1.json'))
assert(openapi.info.version === CURRENT_CONTRACT_BASELINE.openapiVersion, 'OpenAPI version differs from shared baseline')
assert(openapi['x-endpoint-count'] === CURRENT_CONTRACT_BASELINE.endpointCount, 'OpenAPI endpoint count differs from shared baseline')
assert(openapi['x-database-tables'] === CURRENT_CONTRACT_BASELINE.databaseTables, 'OpenAPI table count differs from shared baseline')
assert(openapi['x-database-tables'] === 31, 'stage 7 cleanup must leave 31 OpenAPI tables')
assert(!openapi.paths['/submissions/{submission_id}/files/{file_type}'], 'legacy fixed-file path still exists in OpenAPI')
const openapiSource = read('docs/api/openapi-v1.json')
for (const removedField of ['demo_video_url', 'git_repo_url', 'edition_work_policy']) {
  assert(!openapiSource.includes(removedField), `OpenAPI still contains legacy field ${removedField}`)
}

const summary = read('docs/api/接口汇总.md')
assert(summary.includes(`文档版本：${CURRENT_CONTRACT_BASELINE.openapiVersion}`), 'interface summary version is stale')
assert(summary.includes(`接口数量：${CURRENT_CONTRACT_BASELINE.endpointCount}`), 'interface summary endpoint count is stale')
assert(summary.includes('数据库有效表数量：31'), 'interface summary must state cleaned OpenAPI table count 31')

const persistenceDoc = read('docs/db/data-persistence-overview.md')
assert(persistenceDoc.includes('x-database-tables'), 'database overview must explain OpenAPI table count口径')
assert(persistenceDoc.includes('contest_stage7_cleanup_it_20261219'), 'database overview must cite isolated physical-table evidence')
assert(persistenceDoc.includes('cleanup 成功后 **37 张**'), 'database overview must record measured physical table count 37')
assert(!persistenceDoc.includes('uk_work_file_type(submission_id, file_type)`；'), 'database overview still describes legacy index as current')
assert(!persistenceDoc.includes('EditionWorkPolicyDO` / `EditionWorkPolicyMapper` 是历史遗留代码'), 'database overview still claims old artifacts remain')

const urlIntegrity = read('docs/sql/2026-12-19-work-review-scoring-legacy-url-integrity.sql')
assert(urlIntegrity.includes('work_review_scoring_legacy_url_integrity_passed'), 'independent URL integrity result marker missing')
const cleanup = read('docs/sql/2026-12-10-work-review-scoring-cleanup.sql')
assert(cleanup.includes('2026-12-19-work-review-scoring-legacy-url-integrity.sql'), 'cleanup must reference independent URL pre-check')
assert(cleanup.includes('work_review_scoring_cleanup_completed_without_business_row_deletion'), 'cleanup result marker missing')

const changelog = read('docs/business/business-core/CHANGELOG.md')
assert(
  changelog.includes('2026-12-19 - 阶段 7 旧作品材料模型清理'),
  'changelog is missing stage 7 cleanup entry',
)

console.log(
  JSON.stringify(
    {
      ok: true,
      old_code_removed: true,
      active_dynamic_material_preserved: true,
      current_openapi_version: openapi.info.version,
      current_openapi_endpoints: openapi['x-endpoint-count'],
      openapi_tables: openapi['x-database-tables'],
      isolated_physical_tables_after_cleanup: 37,
      independent_legacy_url_check: true,
    },
    null,
    2,
  ),
)
