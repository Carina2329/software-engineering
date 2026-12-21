<script setup lang="ts">
/**
 * 届次统一编辑工作区（罗同学参与的作品与评审管理入口）。
 *
 * 【页面是什么】一个届次的“基本设置、赛道、作品材料、评分维度、赛程节点”不拆成多个孤岛页面，
 * 而是在同一个工作区里用查询参数 tab 切换。这样选中哪个届次、当前在哪一页签都能写进 URL，
 * 刷新/复制链接可恢复，返回列表也不会丢上下文。
 *
 * 【未保存保护】基础信息表单、材料面板、评分维度面板各自维护 dirty 状态。基础表单用
 * baseSavedSnapshot 与服务端最近一次结果比较；子面板通过 activePanelDirty/activePanelSaving
 * 把状态上报。workspaceDirty 是二者并集：要么基础表单脏，要么当前子面板脏。切换页签、切届次、
 * 浏览器后退/关闭标签前统一询问；保存进行中不能被误判成“无修改”而放行。
 *
 * 【权限边界】canCreate/canUpdate/canPublish 等只决定按钮是否可见可点，是体验层控制；
 * 后端仍会用 @PreAuthorize、数据范围和状态时间重新鉴权，前端隐藏不等于安全。
 * 页签内容以独立面板组件复用，材料与评分维度不是独立路由页面。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import {
  createContestEdition,
  createContestIdempotencyKey,
  createEditionMilestone,
  getContest,
  getContestEdition,
  getContestErrorMessage,
  listContestEditions,
  listEditionMilestones,
  publishContestEdition,
  updateContestEdition,
  updateEditionMilestone,
} from '../../api/contest'
import { ApiError } from '../../api/request'
import {
  EDITION_STATUS_LABELS,
  EDITION_VISIBILITY_OPTIONS,
  ENTRY_MODE_OPTIONS,
  CONTEST_LEVEL_OPTIONS,
  MILESTONE_NODE_OPTIONS,
  TEAM_SIZE_OPTIONS,
  formatContestDateTime,
  toApiDateTime,
  toDateTimeInput,
} from '../../types/contest'
import type {
  ContestDetail,
  ContestLevel,
  EditionDetail,
  EditionItem,
  EditionStatus,
  EditionVisibility,
  EntryMode,
  Milestone,
  MilestoneNodeType,
  TeamSizeMode,
} from '../../types/contest'
import { listOrganizations, listSchools } from '../../api/organization'
import type { OrganizationItem, SchoolItem } from '../../types/organization'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import SchoolQuotaEditor from '../../components/team/SchoolQuotaEditor.vue'
import TrackEditor from '../../components/contest/TrackEditor.vue'
import EditionWorkspaceHeader from '../../components/contest/EditionWorkspaceHeader.vue'
import EditionWorkspaceTabs from '../../components/contest/EditionWorkspaceTabs.vue'
import AdminWorkspaceHeader from '../../components/common/AdminWorkspaceHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../components/common/WorkspaceSurface.vue'
import EditionMaterialsPanel from './EditionMaterialsPanel.vue'
import EditionRubricsPanel from './EditionRubricsPanel.vue'
import type { SchoolQuotaItem } from '../../types/team'

interface EditionForm {
  edition_name: string
  year: number
  owner_org_id: string
  level: ContestLevel
  school_id: string
  province_code: string
  visibility: EditionVisibility
  entry_mode: EntryMode
  cross_school_team_allowed: boolean
  register_deadline: string
  work_deadline: string
  review_start: string
  publish_start: string
  publish_end: string
  team_size_mode: TeamSizeMode
  fixed_team_size: number
  min_team_size: number
  max_team_size: number
  max_teams_per_teacher: number
  version: number | null
}

interface MilestoneForm {
  node_type: MilestoneNodeType
  node_name: string
  start_time: string
  end_time: string
  enabled: boolean
  version: number | null
}

interface BasicSavedState {
  form: EditionForm
  schoolQuotas: SchoolQuotaItem[]
}

const route = useRoute()
const router = useRouter()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
const canCreate = computed(() => hasPermission('edition:create'))
const canUpdate = computed(() => hasPermission('edition:update'))
const canPublish = computed(() => hasPermission('edition:publish'))
const canCreateMilestone = computed(() => hasPermission('edition:milestone:create'))
const canUpdateMilestone = computed(() => hasPermission('edition:milestone:update'))
const canViewRubrics = computed(() => hasPermission('review:rubric:list'))

const contestId = computed(() => {
  const value = route.params.contestId
  return Array.isArray(value) ? String(value[0] ?? '') : String(value ?? '')
})

const loading = ref(false)
const contest = ref<ContestDetail | null>(null)
const editions = ref<EditionItem[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const yearFilter = ref<number | undefined>()
const statusFilter = ref<EditionStatus | ''>('')
const organizations = ref<OrganizationItem[]>([])
const schools = ref<SchoolItem[]>([])

const editorVisible = ref(false)
const editorMode = ref<'create' | 'edit'>('create')
const saving = ref(false)
const formError = ref('')
const formRef = ref<FormInstance>()
const selectedEdition = ref<EditionDetail | null>(null)
const baseSavedSnapshot = ref('')
const savedBasicState = ref<BasicSavedState | null>(null)
const activePanelDirty = ref(false)
const activePanelSaving = ref(false)
const schoolQuotas = ref<SchoolQuotaItem[]>([])
const schoolQuotaEditorRef = ref<{ validate: () => boolean }>()
const idempotencyKey = ref('')
// URL 是页签状态的单一来源：先解析 query.tab，再按权限/是否选中届次决定实际可显示的页签。
const workspaceTab = computed<'basic' | 'tracks' | 'materials' | 'rubrics' | 'milestones'>(() => {
  const value = Array.isArray(route.query.tab) ? route.query.tab[0] : route.query.tab
  return value === 'tracks'
    || value === 'materials'
    || value === 'rubrics'
    || value === 'milestones'
    ? value
    : 'basic'
})
const requestedEditionId = computed(() => {
  const value = route.query.edition_id
  return Array.isArray(value) ? String(value[0] ?? '') : String(value ?? '')
})
const form = reactive<EditionForm>(emptyEditionForm())
const rules: FormRules = {
  edition_name: [
    { required: true, message: '请输入届次名称', trigger: 'blur' },
    { max: 128, message: '届次名称不能超过 128 个字符', trigger: 'blur' },
  ],
}

const milestones = ref<Milestone[]>([])
const milestoneLoading = ref(false)
const milestoneLoaded = ref(false)
const milestoneForbidden = ref(false)
const milestoneLoadError = ref('')
const milestoneVisible = ref(false)
const milestoneMode = ref<'create' | 'edit'>('create')
const milestoneSaving = ref(false)
const milestoneError = ref('')
const milestoneFormRef = ref<FormInstance>()
const milestoneId = ref('')
const milestoneKey = ref('')
const milestoneForm = reactive<MilestoneForm>(emptyMilestoneForm())
const milestoneRules: FormRules = {
  node_type: [{ required: true, message: '请选择节点类型', trigger: 'change' }],
  node_name: [
    { required: true, message: '请输入节点名称', trigger: 'blur' },
    { max: 64, message: '节点名称不能超过 64 个字符', trigger: 'blur' },
  ],
  start_time: [{ required: true, message: '请选择开始时间', trigger: 'change' }],
  end_time: [{ required: true, message: '请选择结束时间', trigger: 'change' }],
}

const editable = computed(() => {
  if (editorMode.value === 'create') return canCreate.value
  return canUpdate.value && !(selectedEdition.value?.read_only ?? false)
})
const basicDirty = computed(() =>
  editorVisible.value
  && baseSavedSnapshot.value !== ''
  && baseSavedSnapshot.value !== serializeBasicState(),
)
// 工作区整体是否有未保存内容：基础表单或当前已挂载的子面板任一为脏都必须拦截离开。
const workspaceDirty = computed(() => basicDirty.value || activePanelDirty.value)

const availableOwners = computed(() => {
  const expectedType = form.level === 'SCHOOL'
    ? 'SCHOOL'
    : form.level === 'PROVINCE'
      ? 'PROVINCE_ORGANIZER'
      : 'NATIONAL_ORGANIZER'
  return organizations.value.filter((item) => item.org_type === expectedType)
})

/**
 * 届次不单独维护分类，只展示从竞赛主档继承来的分类。
 *
 * 这保证同一个竞赛系列的所有届次分类一致；历史未分类竞赛显示“未分类”，
 * 且不会进入相似竞赛推荐。
 */
const contestCategoryLabel = computed(() => contest.value?.category_name || '未分类')

function yearValue(value: number | undefined): string {
  return value ? String(value) : ''
}

function isYearOutOfRange(date: Date): boolean {
  const year = date.getFullYear()
  return year < 2000 || year > 2100
}

function updateYearFilter(value: string): void {
  yearFilter.value = value ? Number(value) : undefined
}

function updateFormYear(value: string): void {
  form.year = value ? Number(value) : new Date().getFullYear()
}

const provinceOptions = computed(() => {
  const values = new Map<string, string>()
  for (const school of schools.value) {
    values.set(school.province_code, school.province_name)
  }
  for (const organization of organizations.value) {
    if (organization.province_code) {
      values.set(organization.province_code, organization.province_code)
    }
  }
  if (form.province_code && !values.has(form.province_code)) {
    values.set(form.province_code, form.province_code)
  }
  return [...values.entries()].map(([value, label]) => ({ value, label }))
})

const loadContest = async (): Promise<void> => {
  if (!contestId.value) return
  contest.value = await getContest(contestId.value)
}

const loadScopeOptions = async (): Promise<void> => {
  try {
    const [organizationPage, schoolPage] = await Promise.all([
      listOrganizations({ page: 1, size: 100 }),
      listSchools({ page: 1, size: 100 }),
    ])
    organizations.value = organizationPage.items
    schools.value = schoolPage.items
  } catch (error) {
    formError.value = getContestErrorMessage(error, '组织与学校选项加载失败')
  }
}

const loadEditions = async (): Promise<void> => {
  if (!contestId.value) return
  loading.value = true
  try {
    const data = await listContestEditions(contestId.value, {
      page: page.value,
      size: size.value,
      sort: '-created_at',
      year: yearFilter.value,
      status: statusFilter.value || undefined,
    })
    editions.value = data.items
    total.value = data.total
  } finally {
    loading.value = false
  }
}

const loadAll = async (): Promise<void> => {
  try {
    await Promise.all([
      loadContest(),
      loadEditions(),
      loadScopeOptions(),
    ])
  } catch (error) {
    ElMessage.error(getContestErrorMessage(error, '竞赛届次加载失败'))
  }
}

const openCreate = (): void => {
  editorMode.value = 'create'
  selectedEdition.value = null
  schoolQuotas.value = []
  milestones.value = []
  savedBasicState.value = null
  activePanelDirty.value = false
  activePanelSaving.value = false
  Object.assign(form, emptyEditionForm())
  captureBasicSnapshot()
  formError.value = ''
  idempotencyKey.value = createContestIdempotencyKey()
  editorVisible.value = true
  void router.replace({
    query: {
      ...route.query,
      edition_id: undefined,
      tab: 'basic',
    },
  })
}

const openEdit = async (row: EditionItem, syncUrl = true): Promise<void> => {
  editorMode.value = 'edit'
  formError.value = ''
  idempotencyKey.value = createContestIdempotencyKey()
  try {
    const detail = await getContestEdition(row.id)
    selectedEdition.value = detail
    schoolQuotas.value = (detail.school_quotas ?? []).map((quota) => ({
      school_id: quota.school_id,
      max_teams: quota.max_teams,
      used_teams: quota.used_teams,
    }))
    Object.assign(form, editionToForm(detail))
    captureBasicSnapshot()
    editorVisible.value = true
    await loadMilestones()
    if (syncUrl) {
      await router.replace({
        query: {
          ...route.query,
          edition_id: detail.id,
          tab: workspaceTab.value,
        },
      })
    }
  } catch (error) {
    ElMessage.error(getContestErrorMessage(error, '届次详情加载失败'))
  }
}

const closeWorkspace = async (): Promise<void> => {
  if (editorMode.value === 'create') {
    if (!await confirmWorkspaceLeave()) return
    resetWorkspace()
    await router.replace({
      name: 'admin-contest-editions',
      params: { contestId: contestId.value },
      query: {},
    })
    return
  }
  await router.push({
    name: 'admin-contest-editions',
    params: { contestId: contestId.value },
    query: {},
  })
}

const resetWorkspace = (): void => {
  editorVisible.value = false
  selectedEdition.value = null
  activePanelDirty.value = false
  activePanelSaving.value = false
  baseSavedSnapshot.value = ''
  savedBasicState.value = null
}

const savePanelDirty = (value: boolean): void => {
  activePanelDirty.value = value
}

const savePanelSaving = (value: boolean): void => {
  activePanelSaving.value = value
}

async function confirmWorkspaceLeave(): Promise<boolean> {
  if (activePanelSaving.value) {
    ElMessage.warning('正在保存，请稍候再切换页面或离开。')
    return false
  }
  if (!workspaceDirty.value) return true
  try {
    await ElMessageBox.confirm(
      '当前页签有未保存修改，确认离开后将丢弃这些修改。是否继续？',
      '放弃未保存修改？',
      {
        type: 'warning',
        confirmButtonText: '仍然离开',
        cancelButtonText: '继续编辑',
      },
    )
    discardActiveDraft()
    return true
  } catch {
    return false
  }
}

onBeforeRouteUpdate(async (to, from) => {
  const changingEdition = to.query.edition_id !== from.query.edition_id
  const changingTab = to.query.tab !== from.query.tab
  if (!changingEdition && !changingTab) return true
  return confirmWorkspaceLeave()
})

onBeforeRouteLeave(confirmWorkspaceLeave)

function handleBeforeUnload(event: BeforeUnloadEvent): void {
  if (!workspaceDirty.value && !activePanelSaving.value) return
  event.preventDefault()
  event.returnValue = ''
}

function serializeBasicState(): string {
  return JSON.stringify({
    form,
    schoolQuotas: schoolQuotas.value,
  })
}

function captureBasicSnapshot(): void {
  baseSavedSnapshot.value = serializeBasicState()
  savedBasicState.value = {
    form: { ...form },
    schoolQuotas: schoolQuotas.value.map((quota) => ({ ...quota })),
  }
}

function discardActiveDraft(): void {
  if (editorMode.value === 'create') {
    resetWorkspace()
    return
  }
  if (workspaceTab.value === 'basic' && savedBasicState.value) {
    Object.assign(form, savedBasicState.value.form)
    schoolQuotas.value = savedBasicState.value.schoolQuotas.map((quota) => ({ ...quota }))
    baseSavedSnapshot.value = serializeBasicState()
  }
  activePanelDirty.value = false
}

const removeBeforeUnloadListener = (): void => {
  window.removeEventListener('beforeunload', handleBeforeUnload)
}

const addBeforeUnloadListener = (): void => {
  window.addEventListener('beforeunload', handleBeforeUnload)
}

onBeforeUnmount(removeBeforeUnloadListener)

const normalizeTeamSize = (): void => {
  if (form.team_size_mode === 'FIXED') {
    form.min_team_size = form.fixed_team_size
    form.max_team_size = form.fixed_team_size
  }
}

const handleLevelChange = (): void => {
  form.school_id = ''
  form.province_code = ''
  form.owner_org_id = ''
  if (form.level === 'SCHOOL') {
    form.visibility = form.visibility === 'PUBLIC' ? 'DRAFT' : form.visibility
  }
}

const handleSchoolChange = (): void => {
  const school = schools.value.find((item) => item.id === form.school_id)
  form.owner_org_id = form.school_id
  form.province_code = school?.province_code ?? ''
}

const handleProvinceChange = (): void => {
  const owner = availableOwners.value.find(
    (item) => item.province_code === form.province_code,
  )
  form.owner_org_id = owner?.id ?? ''
}

const validateEditionForm = (): string => {
  if (!form.edition_name.trim()) return '届次名称不能为空'
  if (form.year < 2000 || form.year > 2100) return '举办年份必须在 2000 到 2100 之间'
  normalizeTeamSize()
  if (form.team_size_mode === 'FIXED') {
    if (form.fixed_team_size < 1 || form.fixed_team_size > 5) {
      return '固定队伍人数必须在 1 到 5 之间'
    }
  } else if (
    form.min_team_size < 1
    || form.max_team_size > 5
    || form.min_team_size > form.max_team_size
  ) {
    return '范围人数需满足 1 ≤ 最少人数 ≤ 最多人数 ≤ 5'
  }
  if (form.max_teams_per_teacher < 1 || form.max_teams_per_teacher > 10) {
    return '每位教师指导队伍上限必须在 1 到 10 之间'
  }
  if (!form.owner_org_id) return '请选择主办组织'
  if (form.level === 'SCHOOL' && !form.school_id) return '校级比赛必须选择所属学校'
  if (form.level === 'PROVINCE' && !form.province_code) return '省级比赛必须选择省份'
  return ''
}

const saveEdition = async (): Promise<void> => {
  if (!formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  const validationError = validateEditionForm()
  if (validationError) {
    formError.value = validationError
    return
  }
  if (editorMode.value === 'edit' && !schoolQuotaEditorRef.value?.validate()) return
  if (editorMode.value === 'edit' && form.version === null) {
    formError.value = '页面内容还没有加载完整，请刷新后重试'
    return
  }

  saving.value = true
  formError.value = ''
  try {
    const payload = {
      edition_name: form.edition_name.trim(),
      owner_org_id: form.owner_org_id,
      level: form.level,
      school_id: form.level === 'SCHOOL' ? form.school_id : null,
      province_code: form.level === 'PROVINCE' ? form.province_code : null,
      visibility: form.visibility,
      entry_mode: form.entry_mode,
      cross_school_team_allowed: form.cross_school_team_allowed,
      register_deadline: toApiDateTime(form.register_deadline),
      work_deadline: toApiDateTime(form.work_deadline),
      review_start: toApiDateTime(form.review_start),
      publish_start: toApiDateTime(form.publish_start),
      publish_end: toApiDateTime(form.publish_end),
      min_team_size: form.min_team_size,
      max_team_size: form.max_team_size,
      team_size_mode: form.team_size_mode,
      max_teams_per_teacher: form.max_teams_per_teacher,
    }
    if (editorMode.value === 'create') {
      const result = await createContestEdition(
        contestId.value,
        { ...payload, year: form.year },
        idempotencyKey.value,
      )
      ElMessage.success('届次草稿已创建')
      editorVisible.value = false
      await loadEditions()
      const created = editions.value.find((item) => item.id === result.id)
      if (created) await openEdit(created)
    } else {
      if (!selectedEdition.value || form.version === null) return
      await updateContestEdition(
        selectedEdition.value.id,
        {
          ...payload,
          version: form.version,
          school_quotas: schoolQuotas.value.map((quota) => ({
            school_id: quota.school_id.trim(),
            max_teams: quota.max_teams,
          })),
        },
        idempotencyKey.value,
      )
      ElMessage.success('基础信息已保存')
      const id = selectedEdition.value.id
      await loadEditions()
      const row = editions.value.find((item) => item.id === id)
      if (row) await openEdit(row)
    }
  } catch (error) {
    formError.value = getContestErrorMessage(error, '保存届次失败')
  } finally {
    saving.value = false
  }
}

const publish = async (row?: EditionItem): Promise<void> => {
  const edition = row ? await getContestEdition(row.id) : selectedEdition.value
  if (!edition) return
  try {
    await ElMessageBox.confirm(
      '发布前会检查时间安排、队伍人数、教师指导人数和赛题设置是否符合要求。发布后赛事进入报名中，是否继续？',
      '发布届次',
      { type: 'warning', confirmButtonText: '确认发布', cancelButtonText: '取消' },
    )
    await publishContestEdition(
      edition.id,
      edition.version,
      createContestIdempotencyKey(),
    )
    ElMessage.success('届次已发布为报名中')
    await loadEditions()
    if (selectedEdition.value?.id === edition.id) {
      const refreshed = await getContestEdition(edition.id)
      selectedEdition.value = refreshed
      schoolQuotas.value = refreshed.school_quotas.map((quota) => ({
        school_id: quota.school_id,
        max_teams: quota.max_teams,
        used_teams: quota.used_teams,
      }))
      Object.assign(form, editionToForm(refreshed))
      captureBasicSnapshot()
    }
  } catch (error) {
    if (error === 'cancel' || error === 'close') return
    ElMessage.error(getContestErrorMessage(error, '届次发布失败'))
  }
}

const loadMilestones = async (): Promise<void> => {
  if (!selectedEdition.value) return
  milestoneLoading.value = true
  milestoneLoaded.value = false
  milestoneForbidden.value = false
  milestoneLoadError.value = ''
  try {
    milestones.value = await listEditionMilestones(selectedEdition.value.id)
  } catch (error) {
    milestones.value = []
    if (error instanceof ApiError && error.status === 403) {
      milestoneForbidden.value = true
    } else {
      milestoneLoadError.value = getContestErrorMessage(
        error,
        '赛程节点暂时加载失败，请稍后重试。',
      )
    }
  } finally {
    milestoneLoading.value = false
    milestoneLoaded.value = true
  }
}

const openMilestoneCreate = (): void => {
  milestoneMode.value = 'create'
  milestoneId.value = ''
  Object.assign(milestoneForm, emptyMilestoneForm())
  milestoneError.value = ''
  milestoneKey.value = createContestIdempotencyKey()
  milestoneVisible.value = true
}

const openMilestoneEdit = (row: Milestone): void => {
  milestoneMode.value = 'edit'
  milestoneId.value = row.id
  milestoneForm.node_type = row.node_type
  milestoneForm.node_name = row.node_name
  milestoneForm.start_time = toDateTimeInput(row.start_time)
  milestoneForm.end_time = toDateTimeInput(row.end_time)
  milestoneForm.enabled = row.enabled
  milestoneForm.version = row.version
  milestoneError.value = ''
  milestoneKey.value = createContestIdempotencyKey()
  milestoneVisible.value = true
}

const saveMilestone = async (): Promise<void> => {
  if (!milestoneFormRef.value || !selectedEdition.value) return
  const valid = await milestoneFormRef.value.validate().catch(() => false)
  if (!valid) return
  if (!milestoneForm.start_time || !milestoneForm.end_time) return
  if (milestoneForm.start_time >= milestoneForm.end_time) {
    milestoneError.value = '节点开始时间必须早于结束时间'
    return
  }
  if (milestoneMode.value === 'edit' && milestoneForm.version === null) {
    milestoneError.value = '页面内容还没有加载完整，请刷新后重试'
    return
  }

  milestoneSaving.value = true
  milestoneError.value = ''
  try {
    const payload = {
      node_name: milestoneForm.node_name.trim(),
      start_time: toApiDateTime(milestoneForm.start_time) ?? '',
      end_time: toApiDateTime(milestoneForm.end_time) ?? '',
      enabled: milestoneForm.enabled,
    }
    if (milestoneMode.value === 'create') {
      await createEditionMilestone(
        selectedEdition.value.id,
        { ...payload, node_type: milestoneForm.node_type },
        milestoneKey.value,
      )
      ElMessage.success('赛程节点已新增')
    } else {
      if (milestoneForm.version === null) return
      await updateEditionMilestone(
        milestoneId.value,
        { ...payload, version: milestoneForm.version },
        milestoneKey.value,
      )
      ElMessage.success('赛程节点已更新')
    }
    milestoneVisible.value = false
    await loadMilestones()
  } catch (error) {
    milestoneError.value = getContestErrorMessage(error, '保存赛程节点失败')
  } finally {
    milestoneSaving.value = false
  }
}

const statusTagType = (status: EditionStatus): 'info' | 'success' | 'warning' | 'danger' => {
  if (status === 'DRAFT') return 'info'
  if (status === 'REGISTERING' || status === 'SUBMITTING') return 'success'
  if (status === 'REVIEWING' || status === 'PUBLISHING') return 'warning'
  return 'danger'
}

onMounted(async () => {
  addBeforeUnloadListener()
  void ensureCurrentMenus().catch(() => undefined)
  await loadAll()
  if (requestedEditionId.value) {
    const requested = editions.value.find((item) => item.id === requestedEditionId.value)
    if (requested) await openEdit(requested, false)
  }
})

watch(requestedEditionId, async (editionId) => {
  if (!editionId) {
    if (editorVisible.value) resetWorkspace()
    return
  }
  if (selectedEdition.value?.id === editionId) return
  const requested = editions.value.find((item) => item.id === editionId)
  if (requested) await openEdit(requested, false)
})

watch(workspaceTab, () => {
  activePanelDirty.value = false
  activePanelSaving.value = false
})

function emptyEditionForm(): EditionForm {
  const now = new Date()
  return {
    edition_name: '',
    year: now.getFullYear(),
    owner_org_id: '',
    level: 'SCHOOL',
    school_id: '',
    province_code: '',
    visibility: 'DRAFT',
    entry_mode: 'OPEN',
    cross_school_team_allowed: false,
    register_deadline: toDateTimeInput(
      new Date(now.getTime() + 7 * 24 * 60 * 60 * 1000).toISOString(),
    ),
    work_deadline: toDateTimeInput(
      new Date(now.getTime() + 21 * 24 * 60 * 60 * 1000).toISOString(),
    ),
    review_start: toDateTimeInput(
      new Date(now.getTime() + 28 * 24 * 60 * 60 * 1000).toISOString(),
    ),
    publish_start: toDateTimeInput(
      new Date(now.getTime() + 35 * 24 * 60 * 60 * 1000).toISOString(),
    ),
    publish_end: toDateTimeInput(
      new Date(now.getTime() + 42 * 24 * 60 * 60 * 1000).toISOString(),
    ),
    team_size_mode: 'RANGE',
    fixed_team_size: 3,
    min_team_size: 2,
    max_team_size: 5,
    max_teams_per_teacher: 3,
    version: null,
  }
}

function emptyMilestoneForm(): MilestoneForm {
  const now = new Date()
  return {
    node_type: 'WORK_END',
    node_name: '',
    start_time: toDateTimeInput(
      new Date(now.getTime() + 2 * 24 * 60 * 60 * 1000).toISOString(),
    ),
    end_time: toDateTimeInput(
      new Date(now.getTime() + 2 * 24 * 60 * 60 * 1000 + 60 * 60 * 1000).toISOString(),
    ),
    enabled: true,
    version: null,
  }
}

function editionToForm(detail: EditionDetail): EditionForm {
  return {
    edition_name: detail.edition_name,
    year: detail.year,
    owner_org_id: detail.owner_org_id,
    level: detail.level,
    school_id: detail.school_id ?? '',
    province_code: detail.province_code ?? '',
    visibility: detail.visibility,
    entry_mode: detail.entry_mode,
    cross_school_team_allowed: detail.cross_school_team_allowed,
    register_deadline: toDateTimeInput(detail.register_deadline),
    work_deadline: toDateTimeInput(detail.work_deadline),
    review_start: toDateTimeInput(detail.review_start),
    publish_start: toDateTimeInput(detail.publish_start),
    publish_end: toDateTimeInput(detail.publish_end),
    team_size_mode: detail.team_size_mode,
    fixed_team_size: detail.min_team_size,
    min_team_size: detail.min_team_size,
    max_team_size: detail.max_team_size,
    max_teams_per_teacher: detail.max_teams_per_teacher,
    version: detail.version,
  }
}
</script>

<template>
  <div class="edition-admin-page">
    <template v-if="!editorVisible">
      <AdminWorkspaceHeader
        rounded
        :title="contest?.contest_name || '竞赛届次'"
        description="管理该竞赛的历届配置；每一届可单独设置时间、人数、赛道和赛程。"
      >
        <template #meta>
          <StatusTag :label="contestCategoryLabel" tone="info" effect="plain" />
        </template>
        <template #actions>
          <el-button
            plain
            @click="router.push('/admin/contests')"
          >
            返回竞赛列表
          </el-button>
          <el-button v-if="canCreate" type="primary" @click="openCreate">
            创建草稿届次
          </el-button>
        </template>
      </AdminWorkspaceHeader>

      <WorkspaceSurface padded aria-label="届次列表">
      <div class="filter-row">
        <el-select v-model="statusFilter" clearable placeholder="全部状态" class="status-select">
          <el-option
            v-for="(label, value) in EDITION_STATUS_LABELS"
            :key="value"
            :label="label"
            :value="value"
          />
        </el-select>
        <el-date-picker
          class="year-filter"
          :model-value="yearValue(yearFilter)"
          type="year"
          format="YYYY 年"
          value-format="YYYY"
          :disabled-date="isYearOutOfRange"
          placeholder="举办年份"
          @update:model-value="updateYearFilter"
        />
        <el-button type="primary" @click="loadEditions">查询</el-button>
        <el-button @click="yearFilter = undefined; statusFilter = ''; loadEditions()">重置</el-button>
      </div>

      <div class="desktop-edition-table">
        <el-table v-loading="loading" :data="editions" row-key="id" class="edition-table">
        <el-table-column prop="edition_name" label="届次名称" min-width="140" />
        <el-table-column prop="year" label="年份" width="80" />
        <el-table-column label="级别/范围" min-width="130">
          <template #default="{ row }">
            {{ CONTEST_LEVEL_OPTIONS.find((item) => item.value === row.level)?.label }}
            <span class="muted"> · {{ EDITION_VISIBILITY_OPTIONS.find((item) => item.value === row.visibility)?.label }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="owner_org_name" label="主办组织" min-width="130" />
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)">
              {{ EDITION_STATUS_LABELS[row.status as EditionStatus] }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="250" fixed="right">
          <template #default="{ row }">
            <div class="edition-row-actions">
              <el-button v-if="canUpdate" link type="primary" @click="openEdit(row)">
                进入配置
              </el-button>
              <el-button
                v-if="canPublish && row.status === 'DRAFT'"
                link
                type="success"
                @click="publish(row)"
              >
                发布
              </el-button>
              <el-button
                v-if="row.status !== 'DRAFT'"
                link
                type="primary"
                @click="router.push(`/contests/${row.id}`)"
              >
                学生端预览
              </el-button>
            </div>
          </template>
        </el-table-column>
        </el-table>
      </div>

      <ul class="mobile-edition-list" aria-label="届次列表">
        <li v-for="row in editions" :key="row.id" class="mobile-edition-card">
          <div class="mobile-edition-card__heading">
            <div>
              <strong>{{ row.edition_name }}</strong>
              <span>{{ row.year }} 年 · {{ row.owner_org_name }}</span>
            </div>
            <el-tag :type="statusTagType(row.status)">
              {{ EDITION_STATUS_LABELS[row.status as EditionStatus] }}
            </el-tag>
          </div>
          <dl>
            <div>
              <dt>级别与范围</dt>
              <dd>
                {{ CONTEST_LEVEL_OPTIONS.find((item) => item.value === row.level)?.label }}
                · {{ EDITION_VISIBILITY_OPTIONS.find((item) => item.value === row.visibility)?.label }}
              </dd>
            </div>
          </dl>
          <div class="mobile-edition-card__actions">
            <el-button v-if="canUpdate" type="primary" @click="openEdit(row)">
              进入配置
            </el-button>
            <el-button
              v-if="canPublish && row.status === 'DRAFT'"
              type="success"
              plain
              @click="publish(row)"
            >
              发布
            </el-button>
            <el-button
              v-if="row.status !== 'DRAFT'"
              plain
              @click="router.push(`/contests/${row.id}`)"
            >
              学生端预览
            </el-button>
          </div>
        </li>
      </ul>

      <div class="pagination-row">
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="size"
          :total="total"
          :page-sizes="[20, 50, 100]"
          layout="total, sizes, prev, pager, next"
          background
          @current-change="loadEditions"
          @size-change="loadEditions"
        />
      </div>
      </WorkspaceSurface>
    </template>

    <section v-else class="edition-workspace">
      <div class="edition-workspace-masthead">
        <EditionWorkspaceHeader
          variant="brand"
          :contest-name="contest?.contest_name || '当前竞赛'"
          :edition-name="editorMode === 'create'
            ? '创建届次'
            : selectedEdition?.edition_name || '届次配置'"
          :year="editorMode === 'create' ? form.year : selectedEdition?.year"
          :status-label="selectedEdition
            ? EDITION_STATUS_LABELS[selectedEdition.status]
            : ''"
          :status-tone="selectedEdition
            ? statusTagType(selectedEdition.status)
            : 'info'"
          :read-only="selectedEdition?.read_only ?? false"
          @back="closeWorkspace"
        >
          <template v-if="selectedEdition" #meta>
            <span class="deadline-fact">
              <span>报名截止</span>
              <strong>{{ formatContestDateTime(selectedEdition.register_deadline) }}</strong>
            </span>
            <span class="deadline-fact">
              <span>作品截止</span>
              <strong>{{ formatContestDateTime(selectedEdition.work_deadline) }}</strong>
            </span>
          </template>
          <template #default>
            <el-button
              v-if="selectedEdition?.status === 'DRAFT' && canPublish"
              type="success"
              plain
              @click="publish()"
            >
              发布届次
            </el-button>
          </template>
        </EditionWorkspaceHeader>

        <EditionWorkspaceTabs
          v-if="selectedEdition"
          :contest-id="contestId"
          :edition-id="selectedEdition.id"
          :active="workspaceTab"
          variant="integrated"
          :show-materials="canUpdate"
          :show-rubrics="canViewRubrics"
        />
      </div>

      <el-alert
        v-if="formError && workspaceTab === 'basic'"
        :title="formError"
        type="error"
        show-icon
        :closable="false"
        class="form-alert"
      />

      <section
        v-if="workspaceTab === 'basic' || editorMode === 'create'"
        class="workspace-tab-section workspace-tab-section--surface edition-basic-panel"
      >
        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          :disabled="!editable"
          label-position="top"
        >
        <section class="config-section">
          <h3>基础信息</h3>
          <div class="two-column">
            <el-form-item label="届次名称" prop="edition_name">
              <el-input v-model="form.edition_name" maxlength="128" show-word-limit />
            </el-form-item>
            <el-form-item label="举办年份">
              <el-date-picker
                :model-value="yearValue(form.year)"
                type="year"
                format="YYYY 年"
                value-format="YYYY"
                class="full-width"
                :clearable="false"
                :disabled-date="isYearOutOfRange"
                :disabled="editorMode === 'edit'"
                @update:model-value="updateFormYear"
              />
            </el-form-item>
          </div>
        </section>

        <section class="config-section">
          <h3>比赛归属与范围</h3>
          <p class="section-hint">
            校级比赛需要选择所属学校，省级比赛需要选择所属省份，国家级比赛不需要填写学校和省份。草稿仅相关管理员可见。
          </p>
          <div class="two-column">
            <el-form-item label="比赛级别">
              <el-select v-model="form.level" class="full-width" @change="handleLevelChange">
                <el-option
                  v-for="option in CONTEST_LEVEL_OPTIONS"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                />
              </el-select>
            </el-form-item>
            <el-form-item label="主办组织">
              <el-select
                v-model="form.owner_org_id"
                class="full-width"
                filterable
                placeholder="请选择授权范围内的主办组织"
              >
                <el-option
                  v-for="item in availableOwners"
                  :key="item.id"
                  :label="`${item.org_name}（${item.org_code}）`"
                  :value="item.id"
                />
              </el-select>
            </el-form-item>
            <el-form-item v-if="form.level === 'SCHOOL'" label="所属学校">
              <el-select
                v-model="form.school_id"
                class="full-width"
                filterable
                @change="handleSchoolChange"
              >
                <el-option
                  v-for="school in schools"
                  :key="school.id"
                  :label="`${school.school_name}（${school.province_name}）`"
                  :value="school.id"
                />
              </el-select>
            </el-form-item>
            <el-form-item v-if="form.level === 'PROVINCE'" label="所属省份">
              <el-select
                v-model="form.province_code"
                class="full-width"
                filterable
                @change="handleProvinceChange"
              >
                <el-option
                  v-for="province in provinceOptions"
                  :key="province.value"
                  :label="province.label"
                  :value="province.value"
                />
              </el-select>
            </el-form-item>
            <el-form-item label="可见范围">
              <el-select v-model="form.visibility" class="full-width">
                <el-option
                  v-for="option in EDITION_VISIBILITY_OPTIONS"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                />
              </el-select>
            </el-form-item>
            <el-form-item label="参赛资格模式">
              <el-select v-model="form.entry_mode" class="full-width">
                <el-option
                  v-for="option in ENTRY_MODE_OPTIONS"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                />
              </el-select>
            </el-form-item>
          </div>
          <el-form-item label="允许跨校组队">
            <el-switch v-model="form.cross_school_team_allowed" />
          </el-form-item>
        </section>

        <section class="config-section">
          <h3>核心时间</h3>
          <p class="section-hint">
            报名截止决定能否报名，作品截止决定能否提交作品；后面的赛程节点只用于展示，不影响这些截止时间。
          </p>
          <div class="two-column">
            <el-form-item label="报名截止">
              <el-date-picker
                v-model="form.register_deadline"
                type="datetime"
                value-format="YYYY-MM-DDTHH:mm"
                class="full-width"
              />
            </el-form-item>
            <el-form-item label="作品截止">
              <el-date-picker
                v-model="form.work_deadline"
                type="datetime"
                value-format="YYYY-MM-DDTHH:mm"
                class="full-width"
              />
            </el-form-item>
            <el-form-item label="评审开始">
              <el-date-picker
                v-model="form.review_start"
                type="datetime"
                value-format="YYYY-MM-DDTHH:mm"
                class="full-width"
              />
            </el-form-item>
            <el-form-item label="公示开始">
              <el-date-picker
                v-model="form.publish_start"
                type="datetime"
                value-format="YYYY-MM-DDTHH:mm"
                class="full-width"
              />
            </el-form-item>
            <el-form-item label="公示结束">
              <el-date-picker
                v-model="form.publish_end"
                type="datetime"
                value-format="YYYY-MM-DDTHH:mm"
                class="full-width"
              />
            </el-form-item>
          </div>
          <p class="config-note">
            发布前请确认：报名截止早于作品截止，作品截止早于评审开始，评审开始早于公示开始，公示开始早于公示结束。
          </p>
        </section>

        <section class="config-section">
          <h3>队伍与名额</h3>
          <p class="section-hint">设置每队人数、教师指导上限和学校报名名额。</p>
          <div class="two-column">
            <el-form-item label="人数模式">
              <el-radio-group v-model="form.team_size_mode" @change="normalizeTeamSize">
                <el-radio-button
                  v-for="option in TEAM_SIZE_OPTIONS"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </el-radio-button>
              </el-radio-group>
            </el-form-item>
            <el-form-item label="每位教师最多确认指导队伍数">
              <el-input-number
                v-model="form.max_teams_per_teacher"
                :min="1"
                :max="10"
                controls-position="right"
              />
            </el-form-item>
          </div>
          <el-form-item v-if="form.team_size_mode === 'FIXED'" label="固定队伍人数">
            <el-input-number
              v-model="form.fixed_team_size"
              :min="1"
              :max="5"
              controls-position="right"
              @change="normalizeTeamSize"
            />
          </el-form-item>
          <div v-else class="two-column">
            <el-form-item label="最少人数">
              <el-input-number
                v-model="form.min_team_size"
                :min="1"
                :max="5"
                controls-position="right"
              />
            </el-form-item>
            <el-form-item label="最多人数">
              <el-input-number
                v-model="form.max_team_size"
                :min="1"
                :max="5"
                controls-position="right"
              />
            </el-form-item>
          </div>
          <div v-if="selectedEdition" class="quota-block">
            <SchoolQuotaEditor
              ref="schoolQuotaEditorRef"
              v-model="schoolQuotas"
              :schools="schools"
              :read-only="!editable"
            />
          </div>
        </section>

        </el-form>

        <div class="workspace-footer">
          <el-button @click="closeWorkspace">取消</el-button>
          <el-button v-if="editable" type="primary" :loading="saving" @click="saveEdition">
            {{ editorMode === 'create' ? '创建届次' : '保存基础配置' }}
          </el-button>
        </div>
      </section>

      <section
        v-if="selectedEdition && workspaceTab === 'tracks'"
        class="workspace-tab-section workspace-tab-section--surface"
      >
        <TrackEditor
          :key="`${selectedEdition.id}-${selectedEdition.version}`"
          :edition-id="selectedEdition.id"
          :read-only="!editable"
        />
      </section>

      <section
        v-if="selectedEdition && workspaceTab === 'materials'"
        class="workspace-tab-section workspace-tab-section--surface"
      >
        <EditionMaterialsPanel
          :key="`materials-${selectedEdition.id}`"
          :edition-id="selectedEdition.id"
          :can-update="canUpdate"
          @dirty-change="savePanelDirty"
          @saving-change="savePanelSaving"
        />
      </section>

      <section
        v-if="selectedEdition && workspaceTab === 'rubrics'"
        class="workspace-tab-section workspace-tab-section--surface"
      >
        <EditionRubricsPanel
          :key="`rubrics-${selectedEdition.id}`"
          :edition-id="selectedEdition.id"
          :can-create="hasPermission('review:rubric:create')"
          :can-update="hasPermission('review:rubric:update')"
          :can-delete="hasPermission('review:rubric:delete')"
          @dirty-change="savePanelDirty"
          @saving-change="savePanelSaving"
        />
      </section>

      <section
        v-if="selectedEdition && workspaceTab === 'milestones'"
        class="workspace-tab-section workspace-tab-section--surface milestone-panel"
      >
        <div class="section-heading-row panel-heading">
          <div>
            <h2>节点清单</h2>
            <p class="section-hint">用于展示比赛的重要时间安排，不影响报名和作品提交截止时间。</p>
          </div>
          <div class="panel-heading__actions">
            <span class="panel-count">{{ milestones.length }} 项</span>
            <el-button
              v-if="canCreateMilestone && editable"
              type="primary"
              @click="openMilestoneCreate"
            >
              新增节点
            </el-button>
          </div>
        </div>
        <PageState
          v-if="milestoneLoading && !milestoneLoaded"
          state="loading"
          loading-text="正在加载赛程节点"
        />
        <PageState
          v-else-if="milestoneForbidden"
          state="forbidden"
          title="无权查看赛程节点"
          description="当前账号暂时不能查看赛程安排，请联系赛事管理员。"
        />
        <PageState
          v-else-if="milestoneLoadError"
          state="error"
          title="赛程节点暂时加载失败"
          :description="milestoneLoadError"
          @retry="loadMilestones"
        />
        <PageState
          v-else-if="milestones.length === 0"
          state="empty"
          title="尚未设置赛程节点"
          description="启用后，学生和管理员都能看到这些比赛时间安排。"
        >
          <template #actions>
            <el-button
              v-if="canCreateMilestone && editable"
              type="primary"
              @click="openMilestoneCreate"
            >
              添加第一个节点
            </el-button>
          </template>
        </PageState>
        <template v-else>
          <div class="desktop-milestone-table table-wrap">
            <el-table :data="milestones" border :aria-busy="milestoneLoading">
              <el-table-column label="类型" width="100">
                <template #default="{ row }">
                  {{ MILESTONE_NODE_OPTIONS.find((item) => item.value === row.node_type)?.label }}
                </template>
              </el-table-column>
              <el-table-column prop="node_name" label="名称" min-width="140" />
              <el-table-column label="时间" min-width="260">
                <template #default="{ row }">
                  {{ formatContestDateTime(row.start_time) }} 至 {{ formatContestDateTime(row.end_time) }}
                </template>
              </el-table-column>
              <el-table-column label="启用" width="90">
                <template #default="{ row }">
                  <StatusTag
                    :label="row.enabled ? '已启用' : '未启用'"
                    :tone="row.enabled ? 'success' : 'info'"
                    effect="plain"
                  />
                </template>
              </el-table-column>
              <el-table-column label="操作" width="90" fixed="right">
                <template #default="{ row }">
                  <el-button
                    v-if="canUpdateMilestone && editable"
                    link
                    type="primary"
                    @click="openMilestoneEdit(row)"
                  >
                    编辑
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
          <ul class="mobile-milestone-list" aria-label="赛程节点列表">
            <li v-for="row in milestones" :key="row.id" class="mobile-milestone-card">
              <div class="mobile-milestone-card__heading">
                <strong>{{ row.node_name }}</strong>
                <StatusTag
                  :label="row.enabled ? '已启用' : '未启用'"
                  :tone="row.enabled ? 'success' : 'info'"
                  effect="plain"
                />
              </div>
              <dl>
                <div>
                  <dt>类型</dt>
                  <dd>{{ MILESTONE_NODE_OPTIONS.find((item) => item.value === row.node_type)?.label }}</dd>
                </div>
                <div>
                  <dt>时间</dt>
                  <dd>{{ formatContestDateTime(row.start_time) }} 至 {{ formatContestDateTime(row.end_time) }}</dd>
                </div>
              </dl>
              <el-button
                v-if="canUpdateMilestone && editable"
                type="primary"
                plain
                @click="openMilestoneEdit(row)"
              >
                编辑节点
              </el-button>
            </li>
          </ul>
        </template>
      </section>

    </section>

    <el-drawer
      v-model="milestoneVisible"
      class="config-form-drawer"
      :title="milestoneMode === 'create' ? '新增赛程节点' : '编辑赛程节点'"
      size="min(560px, 100vw)"
      destroy-on-close
    >
      <el-alert
        v-if="milestoneError"
        :title="milestoneError"
        type="error"
        show-icon
        :closable="false"
        class="form-alert"
      />
      <el-form
        ref="milestoneFormRef"
        :model="milestoneForm"
        :rules="milestoneRules"
        label-position="top"
      >
        <el-form-item label="节点类型" prop="node_type">
          <el-select
            v-model="milestoneForm.node_type"
            class="full-width"
            :disabled="milestoneMode === 'edit'"
          >
            <el-option
              v-for="option in MILESTONE_NODE_OPTIONS"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="节点名称" prop="node_name">
          <el-input v-model="milestoneForm.node_name" maxlength="64" show-word-limit />
        </el-form-item>
        <div class="two-column">
          <el-form-item label="开始时间" prop="start_time">
            <el-date-picker
              v-model="milestoneForm.start_time"
              type="datetime"
              value-format="YYYY-MM-DDTHH:mm"
              class="full-width"
            />
          </el-form-item>
          <el-form-item label="结束时间" prop="end_time">
            <el-date-picker
              v-model="milestoneForm.end_time"
              type="datetime"
              value-format="YYYY-MM-DDTHH:mm"
              class="full-width"
            />
          </el-form-item>
        </div>
        <el-form-item label="启用">
          <el-switch v-model="milestoneForm.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="milestoneVisible = false">取消</el-button>
        <el-button type="primary" :loading="milestoneSaving" @click="saveMilestone">
          保存节点
        </el-button>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.edition-admin-page {
  display: grid;
  gap: var(--space-4);
  width: min(1320px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-4) var(--space-5) var(--space-6);
  box-sizing: border-box;
}

.edition-workspace {
  display: grid;
  width: 100%;
  min-width: 0;
  gap: var(--space-4);
}

.edition-workspace-masthead {
  min-width: 0;
  overflow: hidden;
  border: 1px solid rgb(33 87 72 / 0.16);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: 0 10px 28px rgb(23 53 46 / 0.06);
}

.deadline-fact {
  display: inline-flex;
  align-items: baseline;
  gap: var(--space-1);
  padding-left: var(--space-3);
  border-left: 1px solid rgb(255 255 255 / 0.18);
}

.deadline-fact > span {
  color: rgb(255 255 255 / 0.58);
  font-size: var(--font-size-xs);
}

.deadline-fact strong {
  color: rgb(255 255 255 / 0.9);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums;
  font-weight: var(--font-weight-medium);
}

.workspace-tab-section {
  min-width: 0;
}

.workspace-tab-section--surface {
  padding: var(--space-5);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: 0 6px 20px rgb(23 53 46 / 0.04);
}

.workspace-footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
  margin-top: var(--space-5);
  padding-top: var(--space-4);
  border-top: 1px solid var(--color-border);
}

.filter-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
}

.filter-row :deep(.el-input__wrapper),
.filter-row :deep(.el-select__wrapper) {
  min-height: 44px;
}

.filter-row :deep(.el-button) {
  min-height: 44px;
}

.status-select {
  width: 150px;
}

.year-filter {
  width: 170px;
}

.pagination-row {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 16px;
}

.edition-table {
  width: 100%;
  --el-table-border-color: var(--color-border-light);
  --el-table-header-bg-color: var(--color-bg-subtle);
  --el-table-row-hover-bg-color: var(--color-bg-subtle);
  --el-table-header-text-color: var(--color-text-secondary);
  --el-table-text-color: var(--color-text-primary);
}

.edition-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}

.edition-table :deep(th.el-table__cell) {
  height: 48px;
  font-weight: var(--font-weight-semibold);
}

.edition-table :deep(td.el-table__cell) {
  height: 64px;
  vertical-align: middle;
}

.edition-basic-panel {
  display: grid;
  gap: 0;
}

.config-section {
  min-width: 0;
  padding: var(--space-5) 0;
}

.config-section:first-child {
  padding-top: 0;
}

.config-section + .config-section {
  border-top: 1px solid var(--color-border-light);
}

.config-section h3,
.panel-heading h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
  line-height: var(--line-height-normal);
}

.section-hint {
  margin: var(--space-1) 0 var(--space-4);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.config-section h3 + .two-column {
  margin-top: var(--space-4);
}

.config-note {
  margin: var(--space-4) 0 0;
  padding: var(--space-3) var(--space-4);
  border-left: 3px solid var(--color-primary);
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  background: var(--color-bg-subtle);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.quota-block {
  margin-top: var(--space-5);
  padding-top: var(--space-5);
  border-top: 1px solid var(--color-border-light);
}

.two-column {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}

.full-width {
  width: 100%;
}

.form-alert {
  margin-bottom: 16px;
}

.option-copy {
  display: flex;
  flex-direction: column;
  padding: 4px 0;
}

.option-copy small {
  color: #8d9995;
}

.muted {
  color: #8d9995;
}

.section-heading-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.panel-heading {
  align-items: flex-end;
  margin-bottom: var(--space-4);
}

.panel-heading .section-hint {
  margin-bottom: 0;
}

.panel-heading__actions {
  display: flex;
  flex: 0 0 auto;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-2);
}

.panel-count {
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font-size: var(--font-size-xs);
  line-height: 1.5;
}

.table-wrap {
  max-width: 100%;
  min-width: 0;
  overflow-x: auto;
}

.table-wrap :deep(.el-table) {
  min-width: 760px;
}

.mobile-milestone-list {
  display: none;
  gap: var(--space-3);
  margin: 0;
  padding: 0;
  list-style: none;
}

.mobile-milestone-card {
  display: grid;
  min-width: 0;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.mobile-milestone-card__heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.mobile-milestone-card__heading strong {
  min-width: 0;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.mobile-milestone-card__heading :deep(.el-tag) {
  flex: 0 0 auto;
}

.mobile-milestone-card dl,
.mobile-milestone-card dd {
  margin: 0;
}

.mobile-milestone-card dl {
  display: grid;
  gap: var(--space-2);
}

.mobile-milestone-card dl > div {
  display: grid;
  grid-template-columns: 56px minmax(0, 1fr);
  gap: var(--space-3);
}

.mobile-milestone-card dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.mobile-milestone-card dd {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.edition-row-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 2px 8px;
}

.edition-row-actions :deep(.el-button.is-link) {
  min-height: 44px;
  padding-block: 2px;
}

.mobile-edition-list {
  display: none;
  gap: var(--space-3);
  padding: 0;
  margin: 0;
  list-style: none;
}

.mobile-edition-card {
  display: grid;
  min-width: 0;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.mobile-edition-card__heading {
  display: flex;
  min-width: 0;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.mobile-edition-card__heading > div {
  display: grid;
  min-width: 0;
  gap: var(--space-1);
}

.mobile-edition-card__heading strong {
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.mobile-edition-card__heading span,
.mobile-edition-card dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.mobile-edition-card dl,
.mobile-edition-card dd {
  margin: 0;
}

.mobile-edition-card dd {
  margin-top: var(--space-1);
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.mobile-edition-card__actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  padding-top: var(--space-2);
  border-top: 1px solid var(--color-border-light);
}

.mobile-edition-card__actions .el-button {
  flex: 1 1 140px;
}

:global(.config-form-drawer .el-drawer__header) {
  margin: 0;
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

:global(.config-form-drawer .el-drawer__body) {
  padding: var(--space-6);
  overflow-y: auto;
}

:global(.config-form-drawer .el-drawer__footer) {
  padding: var(--space-4) var(--space-6);
  border-top: 1px solid var(--color-border);
}

@media (max-width: 900px) {
  .desktop-milestone-table {
    display: none;
  }

  .mobile-milestone-list {
    display: grid;
  }
}

@media (max-width: 820px) {
  .desktop-edition-table {
    display: none;
  }

  .mobile-edition-list {
    display: grid;
  }
}

@media (max-width: 760px) {
  :global(.config-form-drawer .el-drawer__header),
  :global(.config-form-drawer .el-drawer__body),
  :global(.config-form-drawer .el-drawer__footer) {
    padding-inline: var(--space-4);
  }

  .edition-admin-page {
    gap: var(--space-3);
    padding: var(--space-3);
  }

  .deadline-fact {
    padding-left: 0;
    border-left: 0;
  }

  .filter-row {
    align-items: stretch;
    flex-direction: column;
  }

  .two-column {
    grid-template-columns: 1fr;
  }

  .year-filter {
    width: 100%;
  }

  .panel-heading {
    align-items: stretch;
    flex-direction: column;
  }

  .panel-heading__actions {
    justify-content: flex-start;
  }

  .workspace-footer .el-button {
    flex: 1 1 0;
  }

}
</style>
