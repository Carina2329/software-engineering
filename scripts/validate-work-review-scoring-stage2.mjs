import fs from 'node:fs'
import path from 'node:path'

const root = process.cwd()
const read = relativePath => fs.readFileSync(path.join(root, relativePath), 'utf8')
const assert = (condition, message) => {
  if (!condition) {
    throw new Error(message)
  }
}

const controller = read(
  'backend/src/main/java/com/campus/contest/module/work/controller/WorkSubmissionController.java'
)
const createRequest = read(
  'backend/src/main/java/com/campus/contest/module/work/dto/WorkSubmissionCreateRequest.java'
)
const updateRequest = read(
  'backend/src/main/java/com/campus/contest/module/work/dto/WorkSubmissionUpdateRequest.java'
)
const fileRequest = read(
  'backend/src/main/java/com/campus/contest/module/work/dto/WorkFileSetRequest.java'
)
const policyRequest = read(
  'backend/src/main/java/com/campus/contest/module/work/dto/EditionWorkPolicyUpdateRequest.java'
)
const submissionService = read(
  'backend/src/main/java/com/campus/contest/module/work/service/impl/WorkSubmissionServiceImpl.java'
)
const policyService = read(
  'backend/src/main/java/com/campus/contest/module/work/service/impl/EditionWorkPolicyServiceImpl.java'
)
const editionService = read(
  'backend/src/main/java/com/campus/contest/module/contest/service/impl/EditionServiceImpl.java'
)
const fileAccessMapper = read(
  'backend/src/main/java/com/campus/contest/module/work/mapper/FileAccessScopeMapper.java'
)
const fileContentValidator = read(
  'backend/src/main/java/com/campus/contest/module/work/service/impl/WorkFileContentValidator.java'
)
const changelog = read('docs/business/business-core/CHANGELOG.md')

assert(
  controller.includes('/submissions/{submission_id}/materials/{submission_material_id}/files'),
  'EP-041 dynamic material path is missing'
)
assert(
  controller.includes('/files/{file_id}'),
  'EP-112 file_id path is missing'
)
assert(!createRequest.includes('demo_video_url'), 'EP-037 must not accept demo_video_url')
assert(!createRequest.includes('git_repo_url'), 'EP-037 must not accept git_repo_url')
assert(!updateRequest.includes('demo_video_url'), 'EP-039 must not accept demo_video_url')
assert(!updateRequest.includes('git_repo_url'), 'EP-039 must not accept git_repo_url')
assert(updateRequest.includes('material_urls'), 'EP-039 must accept dynamic material_urls')
assert(fileRequest.includes('file_ids'), 'EP-041 must accept file_ids collection')
assert(policyRequest.includes('material_version'), 'EP-111 must use material_version')
assert(policyRequest.includes('List<MaterialRequest> materials'), 'EP-111 must accept dynamic materials')

for (const token of [
  'lockAndPrepareMaterials',
  'insertMaterialSnapshots',
  'submissionMaterialMapper',
  'MAX_FILES_PER_MATERIAL',
  'MAX_FILES_PER_SUBMISSION',
  'MAX_SUBMISSION_BYTES',
  'updateMaterialUrls',
  'validateSubmissionContent'
]) {
  assert(submissionService.includes(token), `submission service is missing ${token}`)
}
assert(
  submissionService.includes('now.isBefore(edition.getWorkDeadline())'),
  'work writes must use strict now < work_deadline'
)
assert(
  policyService.includes('getMaterialFrozenAt'),
  'dynamic policy service must manage material freeze time'
)
assert(
  policyService.includes('selectActiveByConfigIdForUpdate'),
  'dynamic policy service must lock material definitions'
)
assert(
  editionService.includes('workMaterialProvisioner.ensureDefaults'),
  'edition creation must initialize default dynamic materials'
)
assert(
  editionService.includes('workMaterialProvisioner.hasConfig'),
  'edition publish must validate dynamic material config'
)
assert(
  !editionService.includes('EditionWorkPolicyMapper'),
  'edition service must not depend on legacy work policy mapper'
)
assert(
  fileAccessMapper.includes('material.id = wf.submission_material_id'),
  'file access must traverse work_submission_material'
)
assert(
  fileAccessMapper.includes('ws.id = material.submission_id'),
  'file access must resolve submission through material snapshot'
)
assert(
  !submissionService.includes('fileIds.stream().sorted()'),
  'EP-041 must preserve requested file order for sort_no and version'
)
assert(
  !fileContentValidator.includes('default -> true'),
  'unknown file extensions must not bypass content validation'
)
assert(
  changelog.includes('2026-12-10 - 作品动态材料阶段 2 后端'),
  'changelog is missing the stage 2 entry'
)

console.log(
  JSON.stringify(
    {
      ok: true,
      dynamic_endpoints: ['EP-037', 'EP-039', 'EP-041', 'EP-112'],
      material_state: ['DISABLED', 'OPTIONAL', 'REQUIRED'],
      material_types: ['FILE', 'URL'],
      edition_dynamic_defaults: true,
      dynamic_file_access_chain: true,
      strict_deadline: true,
      file_limits: true
    },
    null,
    2
  )
)
