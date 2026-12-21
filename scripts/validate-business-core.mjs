import fs from 'node:fs'
import path from 'node:path'
import { CURRENT_CONTRACT_BASELINE } from './current-contract-baseline.mjs'

const root = process.cwd()
const fail = (message) => {
  throw new Error(message)
}
const read = (relativePath) => fs.readFileSync(path.join(root, relativePath), 'utf8')
const assert = (condition, message) => {
  if (!condition) fail(message)
}

const openapi = JSON.parse(read('docs/api/openapi-v1.json'))
assert(
  openapi.info.version === CURRENT_CONTRACT_BASELINE.openapiVersion,
  `OpenAPI version must be ${CURRENT_CONTRACT_BASELINE.openapiVersion}`,
)
assert(openapi['x-business-baseline']?.source_branch === 'develop@63c2a14', 'business baseline must use PR12 develop')
assert(
  openapi['x-database-tables'] === CURRENT_CONTRACT_BASELINE.databaseTables,
  `OpenAPI database table count must be ${CURRENT_CONTRACT_BASELINE.databaseTables}`,
)
assert(
  openapi['x-endpoint-count'] === CURRENT_CONTRACT_BASELINE.endpointCount,
  `OpenAPI endpoint count metadata must be ${CURRENT_CONTRACT_BASELINE.endpointCount}`,
)

const operationIds = new Set()
const endpointIds = new Set()
const refs = []
const visit = (value) => {
  if (Array.isArray(value)) {
    value.forEach(visit)
    return
  }
  if (!value || typeof value !== 'object') return
  if (typeof value.$ref === 'string') refs.push(value.$ref)
  visit(Object.values(value))
}
visit(openapi)

for (const item of Object.values(openapi.paths)) {
  for (const operation of Object.values(item)) {
    if (!operation || typeof operation !== 'object') continue
    if (operation.operationId) {
      assert(!operationIds.has(operation.operationId), `duplicate operationId: ${operation.operationId}`)
      operationIds.add(operation.operationId)
    }
    if (operation['x-endpoint-id']) {
      assert(!endpointIds.has(operation['x-endpoint-id']), `duplicate endpoint id: ${operation['x-endpoint-id']}`)
      endpointIds.add(operation['x-endpoint-id'])
    }
  }
}
assert(
  endpointIds.size === CURRENT_CONTRACT_BASELINE.endpointCount,
  `OpenAPI must contain ${CURRENT_CONTRACT_BASELINE.endpointCount} endpoints, got ${endpointIds.size}`,
)

for (const ref of refs) {
  if (!ref.startsWith('#/')) fail(`external ref is not expected in baseline: ${ref}`)
  const target = ref.slice(2).split('/').reduce((current, part) => current?.[part.replaceAll('~1', '/').replaceAll('~0', '~')], openapi)
  assert(target !== undefined, `unresolved ref: ${ref}`)
}

const profilePatch = openapi.paths['/users/me'].patch.requestBody.content['application/json'].schema.properties
assert(JSON.stringify(Object.keys(profilePatch).sort()) === JSON.stringify([
  'college',
  'grade',
  'major',
  'real_name',
  'school_id',
  'student_no',
  'title',
  'version'
].sort()), 'profile patch fields do not match v1.4.0')

const profileGet = openapi.paths['/users/me'].get.responses['200'].content['application/json'].schema.properties.data.properties
for (const field of ['school_id', 'school_name', 'province_code', 'school_verification_status', 'school_review_reason']) {
  assert(profileGet[field], `profile response is missing ${field}`)
}

const contestCreate = openapi.paths['/contests'].post.requestBody.content['application/json'].schema
assert(contestCreate.properties.series_code, 'contest series_code is missing')

const submissionListParameters =
  openapi.paths['/editions/{edition_id}/submissions'].get.parameters
assert(
  submissionListParameters.some((parameter) => parameter.name === 'team_id' && parameter.in === 'query'),
  'EP-036 optional team_id filter is missing',
)

assert(
  openapi.paths['/search/contests/suggest'].get['x-endpoint-id'] === 'EP-118',
  'search suggest endpoint must be registered as EP-118',
)
assert(
  openapi.paths['/search/contests'].get['x-endpoint-id'] === 'EP-119',
  'contest search endpoint must be registered as EP-119',
)
for (const [endpointPath, method, endpointId] of [
  ['/rubrics/{rubric_id}', 'delete', 'EP-114'],
  ['/submissions/{submission_id}/available-reviewers', 'get', 'EP-115'],
  ['/review-assignments/{assignment_id}/cancel', 'post', 'EP-116'],
  ['/editions/{edition_id}/review-progress', 'get', 'EP-117'],
  ['/students/me/teams', 'get', 'EP-124'],
  ['/teachers/me/work-editions', 'get', 'EP-123'],
]) {
  assert(
    openapi.paths[endpointPath]?.[method]?.['x-endpoint-id'] === endpointId,
    `${endpointId} is missing or registered on the wrong operation`,
  )
}

const searchContract = read('docs/business/business-core/search-contract-v1.md')
assert(searchContract.includes('EP-118'), 'search contract is missing EP-118')
assert(searchContract.includes('EP-119'), 'search contract is missing EP-119')
assert(!/EP-109|EP-110/.test(searchContract), 'search contract must not reuse work material endpoint ids')

const searchSourceRoot = path.join(root, 'backend/src/main/java/com/campus/contest/module/search')
const collectFiles = (directory) => fs.readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
  const absolute = path.join(directory, entry.name)
  return entry.isDirectory() ? collectFiles(absolute) : [absolute]
})
const searchSource = collectFiles(searchSourceRoot)
  .filter((file) => file.endsWith('.java'))
  .map((file) => fs.readFileSync(file, 'utf8'))
  .join('\n')
assert(searchSource.includes('EP-118'), 'search source is missing EP-118')
assert(searchSource.includes('EP-119'), 'search source is missing EP-119')
assert(!/EP-109|EP-110/.test(searchSource), 'search source must not reuse work material endpoint ids')

const editionCreate = openapi.paths['/contests/{contest_id}/editions'].post.requestBody.content['application/json'].schema.properties
assert(editionCreate.team_size_mode?.enum?.join(',') === 'FIXED,RANGE', 'team_size_mode enum is missing')
assert(editionCreate.max_teams_per_teacher?.default === 3, 'teacher limit default is missing')
for (const field of ['owner_org_id', 'level', 'school_id', 'province_code', 'visibility', 'entry_mode', 'cross_school_team_allowed']) {
  assert(editionCreate[field], `edition create is missing ${field}`)
}

const editionDetail = openapi.paths['/editions/{edition_id}'].get.responses['200'].content['application/json'].schema.properties.data.properties
for (const field of [
  'registration_open', 'submission_open', 'read_only', 'review_start', 'publish_start', 'publish_end',
  'owner_org_id', 'owner_org_name', 'level', 'school_id', 'province_code', 'visibility', 'entry_mode',
  'cross_school_team_allowed'
]) {
  assert(editionDetail[field], `edition detail is missing ${field}`)
}

const contestDetail = openapi.paths['/contests/{contest_id}'].get.responses['200'].content['application/json'].schema.properties.data
assert(contestDetail.properties.version?.type === 'integer', 'contest detail is missing version')
assert(contestDetail.required?.includes('version'), 'contest detail version must be required')

const milestoneItem = openapi.paths['/editions/{edition_id}/milestones'].get.responses['200'].content['application/json'].schema.properties.data.items
assert(milestoneItem.properties.version?.type === 'integer', 'milestone item is missing version')
assert(milestoneItem.required?.includes('version'), 'milestone version must be required')

const foundationSql = read('docs/sql/2026-11-15-business-core-foundation.sql')
assert(!/CREATE\s+TABLE/i.test(foundationSql), 'business foundation must not create tables')
for (const field of ['team_size_mode', 'max_teams_per_teacher', 'topic_mode', 'topic_change_limit']) {
  assert(foundationSql.includes(field), `foundation SQL is missing ${field}`)
}

const devSeed = read('docs/sql/2026-11-15-business-core-dev-seed.sql')
for (const mode of ['PRESET_UNLIMITED', 'PRESET_LIMITED', 'SELF_PROPOSED', 'NO_TOPIC']) {
  assert(devSeed.includes(mode), `development seed is missing ${mode}`)
}

const multitenantSql = read('docs/sql/2026-11-18-multitenant-foundation.sql')
for (const token of [
  'CREATE TABLE organization',
  'school_id',
  'scope_type',
  'scope_id',
  'school_verification_status',
  'school_review_reason',
  'school_reviewed_by',
  'school_reviewed_at',
  'owner_org_id',
  'province_code',
  'visibility',
  'entry_mode'
]) {
  assert(multitenantSql.includes(token), `multitenant SQL is missing ${token}`)
}

const multitenantSeed = read('docs/sql/2026-11-18-multitenant-dev-seed.sql')
for (const token of ['SC-SCHOOL-A', 'SC-SCHOOL-B', 'HN-SCHOOL-D', 'SERIES-STAT-MODEL', '2026年四川省统计建模省赛']) {
  assert(multitenantSeed.includes(token), `multitenant dev seed is missing ${token}`)
}

const provinceSeed = read('docs/sql/2026-11-19-cn-province-dictionary-seed.sql')
assert(provinceSeed.includes("'CN_PROVINCE'"), 'province dictionary type is missing')
assert(provinceSeed.includes("'510000'"), 'Sichuan province code is missing')
assert(provinceSeed.includes("'430000'"), 'Hunan province code is missing')

const baseSql = read('docs/sql/2026-11-08-contest-db-base.sql')
for (const token of [
  '`email` VARCHAR(1024)',
  '`email_hash` CHAR(64) CHARACTER SET ascii COLLATE ascii_bin',
  'UNIQUE KEY `uk_sys_user_email_hash` (`email_hash`)',
  '`trace_id` VARCHAR(64)',
  '`expected_sha256` CHAR(64)',
  'UNIQUE KEY `uk_file_sha256_storage` (`sha256`, `storage_type`)',
  '`parent_id` BIGINT NULL'
]) {
  assert(baseSql.includes(token), `consolidated base schema is missing ${token}`)
}
assert(
  !baseSql.includes('UNIQUE KEY `uk_sys_user_email`'),
  'consolidated base schema must not keep the legacy uk_sys_user_email index'
)
for (const removedPlaceholderTable of [
  'ai_precheck',
  'ai_precheck_report',
  'result_publication',
  'appeal'
]) {
  assert(
    !baseSql.includes(`\`${removedPlaceholderTable}\``),
    `consolidated base schema must not create unused placeholder table ${removedPlaceholderTable}`,
  )
}
const placeholderCleanupSql = read('docs/sql/2026-12-19-remove-unused-placeholder-tables.sql')
for (const removedPlaceholderTable of [
  'ai_precheck',
  'ai_precheck_report',
  'result_publication',
  'appeal'
]) {
  assert(
    placeholderCleanupSql.includes(`\`${removedPlaceholderTable}\``),
    `placeholder cleanup SQL is missing ${removedPlaceholderTable}`,
  )
}
assert(
  placeholderCleanupSql.includes("SIGNAL SQLSTATE '45000'"),
  'placeholder cleanup SQL must abort instead of deleting non-empty tables',
)
assert(
  placeholderCleanupSql.includes('placeholder table cleanup did not complete'),
  'placeholder cleanup SQL must verify that all four tables were removed',
)

const emailMigrationSql = read('docs/sql/2026-12-19-sys-user-email-encryption.sql')
for (const token of [
  'MODIFY COLUMN email VARCHAR(1024)',
  'ADD COLUMN email_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin',
  'ADD UNIQUE KEY uk_sys_user_email_hash (email_hash)',
  'DROP INDEX uk_sys_user_email'
]) {
  assert(emailMigrationSql.includes(token), `sys_user.email migration SQL is missing ${token}`)
}

const authSeed = read('docs/sql/2026-11-20-auth-dev-seed.sql')
for (const token of ["'ADMIN'", "'student_a'", "'system:user:list'", "'file:upload'"]) {
  assert(authSeed.includes(token), `auth development seed is missing ${token}`)
}
assert(!authSeed.includes('@example.'), 'auth development seed must not write plaintext email')

const multitenantDevSeed = read('docs/sql/2026-11-18-multitenant-dev-seed.sql')
assert(
  !multitenantDevSeed.includes('@example.'),
  'multitenant development seed must not write plaintext email'
)

for (const envFile of ['.env.example', 'docker/.env.example']) {
  const envContent = read(envFile)
  for (const key of ['DB_FIELD_EMAIL_ENCRYPT_KEY=', 'DB_FIELD_EMAIL_INDEX_KEY=']) {
    assert(envContent.includes(key), `${envFile} is missing ${key}`)
  }
}

const freshInstallFiles = read('docker/init/fresh-install-files.txt')
  .split(/\r?\n/)
  .map((line) => line.replace(/#.*$/, '').trim())
  .filter(Boolean)
assert(
  freshInstallFiles.indexOf('2026-11-20-auth-dev-seed.sql') <
    freshInstallFiles.indexOf('2026-11-15-business-core-permissions-seed.sql'),
  'fresh install must create auth roles before binding business permission seeds',
)
assert(
  freshInstallFiles.includes('2026-12-16-ai-assistant-foundation.sql'),
  'fresh install manifest is missing the AI assistant foundation migration',
)
for (const reviewMigration of [
  '2026-12-09-work-review-scoring-preflight.sql',
  '2026-12-10-work-review-scoring-foundation.sql',
  '2026-12-10-work-review-scoring-backfill.sql',
  '2026-12-10-work-review-stage3.sql',
  '2026-12-10-work-review-stage3-permissions-seed.sql',
  '2026-12-12-work-review-stage4.sql',
  '2026-12-19-work-review-scoring-legacy-url-integrity.sql',
  '2026-12-10-work-review-scoring-cleanup.sql',
]) {
  assert(
    freshInstallFiles.includes(reviewMigration),
    `fresh install manifest is missing review migration ${reviewMigration}`,
  )
}

const dockerEnv = read('docker/.env.example')
for (const key of [
  'APP_CORS_ALLOWED_ORIGINS=',
  'AI_ENABLED=',
  'AI_CHAT_BASE_URL=',
  'AI_CHAT_MODEL=',
  'AI_EMBED_BASE_URL=',
  'AI_EMBED_MODEL=',
  'INIT_DEMO_DATA=',
]) {
  assert(dockerEnv.includes(key), `docker/.env.example is missing ${key}`)
}

const deployScript = read('scripts/deploy-docker.ps1')
for (const token of ['replace-with-local-secret', 'Get-EffectiveValue', '-EnvFile $EnvFile']) {
  assert(deployScript.includes(token), `deploy-docker.ps1 is missing deployment hardening: ${token}`)
}

const verifyDeployScript = read('scripts/verify-docker-deploy.ps1')
for (const token of [
  'Get-EffectiveSetting',
  'GATEWAY_HTTP_PORT',
  'INIT_DEMO_DATA',
  'Multi-state demo data',
]) {
  assert(
    verifyDeployScript.includes(token),
    `verify-docker-deploy.ps1 is missing effective-setting handling: ${token}`,
  )
}

const composeYaml = read('docker/docker-compose.yml')
for (const token of [
  'APP_CORS_ALLOWED_ORIGINS',
  'AI_ENABLED',
  './ai-kb:/opt/ai-kb:ro',
  'host.docker.internal:host-gateway',
]) {
  assert(composeYaml.includes(token), `docker-compose.yml is missing ${token}`)
}

const backendProxy = read('docker/nginx/snippets/backend-proxy.inc')
for (const token of [
  'location = /api/v1/ai/chat',
  'proxy_buffering off',
  'proxy_read_timeout 180s',
]) {
  assert(backendProxy.includes(token), `deployment gateway is missing AI SSE rule: ${token}`)
}

const defenseDemoSeed = read('docs/sql/2026-12-21-defense-demo-seed.sql')
for (const token of [
  'MATH_MODELING',
  'PROGRAMMING',
  'ELECTRONIC_DESIGN',
  'INNOVATION',
  'teacher_demo',
  'reviewer_a',
  'DEMO2027001',
  'PENDING_TEACHER',
  'PENDING_ADMIN',
  'student_school_pending',
  '智慧校园能耗分析平台',
  '基于知识图谱的竞赛推荐系统',
  '评审中演示届',
  '校园无障碍地图平台',
  'rubric_frozen_at = COALESCE',
  '@reviewing_rubric_completion_id',
  'contest_milestone',
  'edition_entry_grant',
]) {
  assert(defenseDemoSeed.includes(token), `defense demo seed is missing ${token}`)
}
assert(
  read('docker/init/demo-data-files.txt').includes('2026-12-21-defense-demo-seed.sql'),
  'demo-data manifest is missing the defense demo seed',
)

const emailAcceptance = read('docs/security/sys-user-email-field-encryption-acceptance.md')
const emailBoundary = '本分支只处理 `sys_user.email`；Redis 会话中的 email 不在本次范围内，因此不能宣称“所有数据库和缓存中的邮箱均已加密”。'
assert(emailAcceptance.includes(emailBoundary), 'email acceptance boundary statement is missing')

const rbacIncrement = read('docs/sql/2026-11-03-rbac-auth-foundation.sql')
assert(!rbacIncrement.includes('USE contest_db;'), 'RBAC increment must not hardcode contest_db')
assert(
  rbacIncrement.includes('ON sys_user_role (user_id, role_id);'),
  'RBAC increment must create the legacy two-column unique index'
)

const readme = read('README.md')
assert(
  readme.includes('2026-11-20-auth-dev-seed.sql'),
  'README fresh setup is missing the auth development seed'
)
assert(
  readme.includes('不要再叠加历史增量'),
  'README must distinguish fresh setup from legacy upgrades'
)
assert(readme.includes('SysUserEmailMigrationCommand'), 'README is missing email migration command')
assert(readme.includes('DB_FIELD_EMAIL_ENCRYPT_KEY'), 'README is missing email encryption key documentation')
assert(readme.includes(emailBoundary), 'README is missing email encryption boundary statement')

for (const path of [
  '/schools',
  '/organizations',
  '/organizations/{organization_id}',
  '/role-assignments',
  '/role-assignments/{assignment_id}',
  '/school-affiliations',
  '/school-affiliations/{user_id}'
]) {
  assert(openapi.paths[path], `OpenAPI path is missing ${path}`)
}

assert(
  openapi.paths['/organizations/{organization_id}'].patch.responses['409'],
  'EP-089 must declare 409 conflict'
)
for (const [path, method] of [
  ['/role-assignments', 'post'],
  ['/role-assignments/{assignment_id}', 'patch']
]) {
  for (const responseCode of ['404', '409', '503']) {
    assert(
      openapi.paths[path][method].responses[responseCode],
      `${path} ${method} must declare ${responseCode}`
    )
  }
}
assert(
  openapi.paths['/school-affiliations'].get.responses['404'],
  'EP-092 must declare 404'
)
for (const responseCode of ['404', '503']) {
  assert(
    openapi.paths['/school-affiliations/{user_id}'].patch.responses[responseCode],
    `EP-093 must declare ${responseCode}`
  )
}

const authContract = read('docs/auth-rbac/contract.md')
assert(authContract.includes('文档版本：0.3.1'), 'auth contract version is not 0.3.1')
assert(
  authContract.includes('`scope_type=GLOBAL`、`scope_id=0` 的基础角色'),
  'EP-007 base-role boundary is missing'
)

const summary = read('docs/api/接口汇总.md')
assert(!openapi.paths['/users'].post, 'unimplemented EP-006 POST /users must be removed')
assert(
  !openapi.paths['/submissions/{submission_id}/prechecks'],
  'unimplemented EP-042/EP-043 prechecks path must be removed',
)
assert(
  !openapi.paths['/prechecks/{precheck_id}'],
  'unimplemented EP-044 precheck detail path must be removed',
)
for (const removedEndpointId of ['EP-006', 'EP-042', 'EP-043', 'EP-044']) {
  assert(
    !summary.includes(`| ${removedEndpointId} |`),
    `interface summary must not describe removed endpoint ${removedEndpointId}`,
  )
}
assert(
  summary.includes(`文档版本：${CURRENT_CONTRACT_BASELINE.openapiVersion}`),
  `interface summary version is not ${CURRENT_CONTRACT_BASELINE.openapiVersion}`,
)
assert(
  summary.includes(`接口数量：${CURRENT_CONTRACT_BASELINE.endpointCount}`),
  `interface summary operation count is not ${CURRENT_CONTRACT_BASELINE.endpointCount}`,
)
assert(summary.includes('| EP-114 |'), 'interface summary is missing EP-114')
assert(summary.includes('| EP-115 |'), 'interface summary is missing EP-115')
assert(summary.includes('| EP-116 |'), 'interface summary is missing EP-116')
assert(summary.includes('| EP-117 |'), 'interface summary is missing EP-117')
assert(summary.includes('| EP-118 |'), 'interface summary is missing EP-118')
assert(summary.includes('| EP-119 |'), 'interface summary is missing EP-119')
assert(summary.includes('archive/接口汇总-v1.4.0.md'), 'v1.4.0 archive link is missing')
assert(summary.includes('archive/接口汇总-v1.3.1.md'), 'v1.3.1 archive link is missing')
assert(summary.includes('archive/接口汇总-v1.3.0.md'), 'v1.3.0 archive link is missing')
assert(summary.includes('archive/接口汇总-v1.2.1.md'), 'v1.2.1 archive link is missing')

console.log(
  `business-core contract valid: OpenAPI ${openapi.info.version}, ${endpointIds.size} endpoints, `
  + `${openapi['x-database-tables']} tables, ${refs.length} refs`,
)
