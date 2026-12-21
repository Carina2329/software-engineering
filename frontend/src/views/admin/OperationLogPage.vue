<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getOperationLogDetail, listOperationLogs } from '../../api/operationLog'
import { ApiError } from '../../api/request'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import type {
  OperationLogDetail,
  OperationLogItem,
  OperationLogListQuery,
} from '../../types/operationLog'
import { getUserFacingError } from '../../utils/userFacingError'
import AdminListPage from '../../components/admin/AdminListPage.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import { formatShanghaiTime } from './dashboard/formatShanghaiTime'

/**
 * 操作日志筛选表单状态。
 *
 * 表单字段使用前端可读的 camelCase，真正发起查询前才转换为后端契约的 snake_case，
 * 避免输入框直接依赖接口字段命名。
 */
interface OperationLogFilterForm {
  userId: string
  module: string
  operation: string
  result: string
  traceId: string
  createdRange: [Date, Date] | null
  sort: string
}

/**
 * 已点击“查询”后固化下来的过滤条件。
 *
 * 后续翻页和调整每页数量只使用这一份已应用条件，不读取尚未提交的输入框，避免用户编辑到一半
 * 时翻页导致列表条件和界面显示不一致。
 */
type AppliedLogFilters = Pick<
  OperationLogListQuery,
  'user_id' | 'module' | 'operation' | 'result' | 'trace_id' | 'created_from' | 'created_to'
>

/** 默认按操作时间倒序，再追加 id 倒序，保证同一时刻写入的记录也有稳定分页顺序。 */
const DEFAULT_SORT = '-created_at,-id'
const DEFAULT_PAGE_SIZE = 20
/** 与后端一致的最大查询跨度，前端提前给出友好提示。 */
const MAX_TIME_RANGE_MS = 90 * 24 * 60 * 60 * 1000
const PAGE_SIZE_OPTIONS = [10, 20, 50, 100]
/** 只提供后端白名单允许的排序组合，不把任意字段拼进查询参数。 */
const SORT_OPTIONS = [
  { value: '-created_at,-id', label: '操作时间由近到远' },
  { value: 'created_at,id', label: '操作时间由远到近' },
  { value: '-duration_ms,-created_at', label: '耗时从高到低' },
  { value: 'duration_ms,created_at', label: '耗时从低到高' },
  { value: '-result,-created_at', label: '结果从失败到成功' },
]
/** 把稳定模块码映射为用户可读名称；未知码回退原值，兼容后续新增模块。 */
const MODULE_LABELS: Record<string, string> = {
  AUTH: '账号认证',
  CONTEST: '赛事配置',
  FILE: '文件管理',
  ORGANIZATION: '组织管理',
  PROFILE: '个人资料',
  RBAC: '账号与权限',
  REVIEW: '作品与评审',
  TEAM: '报名与队伍',
  WORK: '作品提交',
}
const MODULE_OPTIONS = Object.entries(MODULE_LABELS).map(([value, label]) => ({
  value,
  label,
}))
/** 操作码到展示文案的映射；只影响页面标签，不改变服务端审计数据。 */
const OPERATION_LABELS: Record<string, string> = {
  LOGIN: '登录',
  LOGOUT: '退出登录',
  PASSWORD_RESET_REQUEST: '申请重置密码',
  PASSWORD_RESET_CONFIRM: '完成重置密码',
  REGISTER: '注册账号',
  CONTEST_CREATE: '创建竞赛',
  CONTEST_UPDATE: '修改竞赛',
  EDITION_CREATE: '创建届次',
  EDITION_PUBLISH: '发布届次',
  EDITION_UPDATE: '修改届次',
  TRACK_CREATE: '创建赛道',
  TRACK_UPDATE: '修改赛道',
  ORGANIZATION_CREATE: '创建组织',
  USER_PROFILE_UPDATE: '修改个人资料',
  ROLE_AUTHORIZE: '更新角色授权',
  ROLE_CREATE: '创建角色',
  ROLE_UPDATE: '修改角色',
  USER_ACCESS_UPDATE: '更新用户权限',
  TEAM_ADMIN_APPROVE: '管理员终审队伍',
  TEAM_CREATE: '创建队伍',
  TEAM_REGISTRATION_SUBMIT: '提交报名',
  TEAM_TEACHER_APPROVE: '教师确认报名',
  TEAM_UPDATE: '修改队伍',
  WORK_FILE_SET: '设置作品文件',
  WORK_POLICY_UPDATE: '修改作品材料要求',
  WORK_SUBMISSION_CREATE: '创建作品草稿',
  WORK_SUBMISSION_SUBMIT: '提交作品',
  WORK_SUBMISSION_UPDATE: '修改作品',
  WORK_SUBMISSION_WITHDRAW: '撤回作品',
  UPLOAD_INIT: '开始上传文件',
  UPLOAD_MERGE: '完成上传文件',
  REVIEW_SCORE_SAVE: '保存评分',
  REVIEW_SCORE_SUBMIT: '提交评分',
}

const { ensureCurrentMenus } = useCurrentMenus()

/** 编辑中的筛选表单，不直接触发请求。 */
const filters = reactive<OperationLogFilterForm>({
  userId: '',
  module: '',
  operation: '',
  result: '',
  traceId: '',
  createdRange: null,
  sort: DEFAULT_SORT,
})
/** 当前列表实际使用的条件与排序，和表单草稿分离。 */
const appliedFilters = ref<AppliedLogFilters>({})
const appliedSort = ref(DEFAULT_SORT)

/** 列表请求状态：只有首次空列表加载时展示整页 loading，刷新时保留已有表格避免闪烁。 */
const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const logs = ref<OperationLogItem[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(DEFAULT_PAGE_SIZE)
const showMoreFilters = ref(false)
const emptyLoading = computed(
  () => loading.value && logs.value.length === 0 && !loadError.value,
)
/** 统计高级筛选里已填写的非默认条件，用于折叠状态下的数量提示。 */
const advancedFilterCount = computed(() => {
  let count = 0
  if (filters.operation.trim()) count += 1
  if (filters.result.trim()) count += 1
  if (filters.traceId.trim()) count += 1
  if (filters.sort !== DEFAULT_SORT) count += 1
  return count
})

/**
 * 列表请求序列号。
 *
 * 用户连续翻页或搜索时可能产生并发请求；只有序号仍为最新值的响应可以写回页面，
 * 防止较慢的旧请求覆盖新筛选结果。
 */
let listRequestSerial = 0

/** 详情抽屉独立状态，避免加载详情时影响列表筛选与分页。 */
const detailVisible = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detail = ref<OperationLogDetail | null>(null)
const selectedLogId = ref<string | null>(null)

/** 详情请求同样用序列号避免快速切换记录时旧响应覆盖新记录。 */
let detailRequestSerial = 0

/** 把服务端已脱敏的 JSON 文本格式化显示；无法解析时保留原文本，不执行内容。 */
const formattedParams = computed(() => formatJson(detail.value?.params))

/** 审计 API 用 SUCCESS 表示成功，也兼容历史数据中的 "0"。 */
const isSuccessResult = (result: string): boolean => (
  result === 'SUCCESS' || result === '0'
)

const resultText = (result: string): string => (
  isSuccessResult(result) ? '成功' : `失败（${result}）`
)

const formatDuration = (durationMs: number | null): string => (
  durationMs === null ? '—' : `${durationMs} ms`
)

const formatText = (value: string | number | null | undefined): string => {
  if (value === null || value === undefined || value === '') return '—'
  return String(value)
}

const moduleLabel = (value: string): string => MODULE_LABELS[value] || value
const operationLabel = (value: string): string => OPERATION_LABELS[value] || value
const actorLabel = (userId: string | null | undefined): string => (
  userId ? `用户 #${userId}` : '未记录操作人'
)

/**
 * 只做 JSON 格式化，不调用 eval 或把内容插入 HTML。
 * 参数内容已在后端脱敏，这里仍按纯文本展示以保持纵深防御。
 */
const formatJson = (raw: string | null | undefined): string => {
  if (!raw || !raw.trim()) return '—'
  try {
    return JSON.stringify(JSON.parse(raw), null, 2)
  } catch {
    return raw
  }
}

const errorMessage = (error: unknown, fallback: string): string => {
  if (error instanceof ApiError && error.status === 403) {
    return '仅平台全局管理员可以查询全平台操作日志。'
  }
  if (error instanceof ApiError && error.status === 404) {
    return '这条日志记录不存在。'
  }
  return getUserFacingError(error, fallback)
}

/**
 * 校验前端表单，规则与后端 OperationLogQueryServiceImpl 保持一致：
 * 用户 ID、字符串长度、结果码、时间区间和最大 90 天跨度。
 * 这样错误能在本地立即提示，同时后端仍保留完整校验作为最终边界。
 */
const validateFilters = (): string | null => {
  const userId = filters.userId.trim()
  if (userId && !/^[1-9]\d*$/.test(userId)) {
    return '请输入正确的操作人编号。'
  }
  if (filters.module.trim().length > 64) {
    return '业务模块不能超过 64 个字符。'
  }
  if (filters.operation.trim().length > 128) {
    return '操作名称不能超过 128 个字符。'
  }
  if (filters.traceId.trim().length > 64) {
    return '请求追踪号不能超过 64 个字符。'
  }

  const result = filters.result.trim()
  if (result && result !== 'SUCCESS' && result !== '0') {
    if (!/^[1-9]\d{0,5}$/.test(result) || Number(result) > 999999) {
      return '执行结果仅支持成功状态或 1～999999 的错误码。'
    }
  }

  if (filters.createdRange) {
    const [from, to] = filters.createdRange
    if (!(from instanceof Date) || !(to instanceof Date)
      || Number.isNaN(from.getTime()) || Number.isNaN(to.getTime())) {
      return '请选择有效的开始时间和结束时间。'
    }
    if (from.getTime() > to.getTime()) {
      return '开始时间不能晚于结束时间。'
    }
    if (to.getTime() - from.getTime() > MAX_TIME_RANGE_MS) {
      return '查询时间跨度不能超过 90 天。'
    }
  }

  return null
}

/** 把表单草稿转换成 API 查询条件，并统一把日期转换为带时区的 ISO 字符串。 */
const buildAppliedFilters = (): AppliedLogFilters => {
  const range = filters.createdRange
  const filtersToApply: AppliedLogFilters = {}
  const userId = filters.userId.trim()
  const moduleName = filters.module.trim()
  const operation = filters.operation.trim()
  const result = filters.result.trim()
  const traceId = filters.traceId.trim()

  if (userId) filtersToApply.user_id = userId
  if (moduleName) filtersToApply.module = moduleName
  if (operation) filtersToApply.operation = operation
  if (result) filtersToApply.result = result
  if (traceId) filtersToApply.trace_id = traceId
  if (range) {
    filtersToApply.created_from = range[0].toISOString()
    filtersToApply.created_to = range[1].toISOString()
  }
  return filtersToApply
}

/**
 * 加载当前页日志。
 *
 * 每次请求递增 serial；响应返回时若 serial 已变化则丢弃，防止旧请求覆盖新页面。
 * 错误统一转成面向管理员的说明，不展示 Axios 堆栈。
 */
const loadLogs = async (): Promise<void> => {
  const serial = ++listRequestSerial
  loading.value = true
  loadError.value = ''
  try {
    const result = await listOperationLogs({
      page: page.value,
      size: size.value,
      sort: appliedSort.value,
      ...appliedFilters.value,
    })
    if (serial !== listRequestSerial) return
    logs.value = result.items
    total.value = result.total
    page.value = result.page
    size.value = result.size
    loaded.value = true
  } catch (error) {
    if (serial !== listRequestSerial) return
    logs.value = []
    total.value = 0
    loadError.value = errorMessage(error, '操作日志加载失败，请稍后重试。')
    loaded.value = true
  } finally {
    if (serial === listRequestSerial) {
      loading.value = false
    }
  }
}

/** 校验并应用表单条件，同时回到第一页；查询按钮和回车键共用这一入口。 */
const search = (): void => {
  const message = validateFilters()
  if (message) {
    ElMessage.warning(message)
    return
  }
  page.value = 1
  appliedFilters.value = buildAppliedFilters()
  appliedSort.value = filters.sort
  void loadLogs()
}

/** 重置表单、已应用条件和分页，再重新请求默认 30 天范围。 */
const reset = (): void => {
  filters.userId = ''
  filters.module = ''
  filters.operation = ''
  filters.result = ''
  filters.traceId = ''
  filters.createdRange = null
  filters.sort = DEFAULT_SORT
  appliedFilters.value = {}
  appliedSort.value = DEFAULT_SORT
  page.value = 1
  size.value = DEFAULT_PAGE_SIZE
  void loadLogs()
}

/** 仅重试当前已应用条件，不重新读取表单草稿。 */
const retryLoad = (): void => {
  void loadLogs()
}

/** 分页操作继续沿用已应用的筛选条件和排序。 */
const handlePageChange = (nextPage: number): void => {
  page.value = nextPage
  void loadLogs()
}

/** 修改每页数量后回到第一页，避免原页码超出新页数。 */
const handleSizeChange = (nextSize: number): void => {
  size.value = nextSize
  page.value = 1
  void loadLogs()
}

/**
 * 加载单条日志详情。
 *
 * 每次切换都清空旧详情并递增 serial；服务端返回的 params 已经是二次脱敏结果，只做只读展示。
 */
const fetchDetail = async (logId: string): Promise<void> => {
  const serial = ++detailRequestSerial
  detailLoading.value = true
  detailError.value = ''
  detail.value = null
  try {
    const result = await getOperationLogDetail(logId)
    if (serial !== detailRequestSerial) return
    detail.value = result
  } catch (error) {
    if (serial !== detailRequestSerial) return
    detailError.value = errorMessage(error, '操作日志详情加载失败，请稍后重试。')
  } finally {
    if (serial === detailRequestSerial) {
      detailLoading.value = false
    }
  }
}

/** 打开详情抽屉并立即发起请求；selectedLogId 供错误页重试使用。 */
const openDetail = (logId: string): void => {
  selectedLogId.value = logId
  detailVisible.value = true
  void fetchDetail(logId)
}

/** 仅重试当前选中的日志，不改变列表状态。 */
const retryDetail = (): void => {
  if (selectedLogId.value) {
    void fetchDetail(selectedLogId.value)
  }
}

/**
 * 复制服务端 trace_id。
 *
 * 该操作可能运行在不安全上下文或受限剪贴板权限下，因此失败时给出可手工复制的提示，
 * 不把异常抛到未处理事件。
 */
const copyTraceId = async (traceId: string | null): Promise<void> => {
  if (!traceId) return
  try {
    if (!navigator.clipboard?.writeText) {
      throw new Error('Clipboard API is unavailable')
    }
    await navigator.clipboard.writeText(traceId)
    ElMessage.success('请求追踪号已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选择请求追踪号')
  }
}

onMounted(() => {
  // 菜单刷新失败不影响日志查询本身；页面仍可依赖已加载的权限上下文继续请求。
  void ensureCurrentMenus().catch(() => undefined)
  void loadLogs()
})
</script>

<template>
  <AdminListPage
    title="日志审计"
    subtitle="查询平台操作日志，并根据请求追踪号、时间范围和请求路径定位问题。"
  >
    <template #actions>
      <el-button :loading="loading" @click="retryLoad">刷新</el-button>
    </template>

    <template #filters>
      <!--
        基础筛选默认展开，高级筛选按需展开。
        所有输入先写入 filters 草稿，点击“查询”后才固化到 appliedFilters 并发起请求。
      -->
      <div class="log-filters" role="search" aria-label="操作日志筛选">
        <label class="log-filter log-filter--range">
          <span>操作时间</span>
          <el-date-picker
            v-model="filters.createdRange"
            type="datetimerange"
            range-separator="至"
            start-placeholder="开始时间"
            end-placeholder="结束时间"
            format="YYYY-MM-DD HH:mm"
            :clearable="true"
            class="full-width"
          />
        </label>
        <label class="log-filter">
          <span>操作人</span>
          <el-input
            v-model="filters.userId"
            clearable
            inputmode="numeric"
            placeholder="输入用户 ID"
            @keyup.enter="search"
          />
        </label>
        <label class="log-filter">
          <span>业务模块</span>
          <el-select
            v-model="filters.module"
            clearable
            filterable
            allow-create
            default-first-option
            placeholder="全部模块"
            class="full-width"
          >
            <el-option
              v-for="option in MODULE_OPTIONS"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </label>
        <div class="log-filter__actions">
          <el-button type="primary" :loading="loading" @click="search">查询</el-button>
          <el-button :disabled="loading" @click="reset">重置</el-button>
          <el-button plain @click="showMoreFilters = !showMoreFilters">
            {{
              showMoreFilters
                ? '收起筛选'
                : advancedFilterCount > 0
                  ? `更多筛选（${advancedFilterCount}）`
                  : '更多筛选'
            }}
          </el-button>
        </div>

        <div v-if="showMoreFilters" class="log-filters__more">
          <label class="log-filter">
            <span>操作名称</span>
            <el-input
              v-model="filters.operation"
              clearable
              maxlength="128"
              placeholder="例如：创建竞赛"
              @keyup.enter="search"
            />
          </label>
          <label class="log-filter">
            <span>执行结果</span>
            <el-select
              v-model="filters.result"
              clearable
              filterable
              allow-create
              default-first-option
              placeholder="全部结果"
              class="full-width"
            >
              <el-option label="成功" value="SUCCESS" />
              <el-option label="成功（结果码 0）" value="0" />
            </el-select>
          </label>
          <label class="log-filter">
            <span>请求追踪号</span>
            <el-input
              v-model="filters.traceId"
              clearable
              maxlength="64"
              placeholder="输入请求追踪号"
              @keyup.enter="search"
            />
          </label>
          <label class="log-filter">
            <span>排序</span>
            <el-select v-model="filters.sort" class="full-width">
              <el-option
                v-for="option in SORT_OPTIONS"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
          </label>
        </div>
      </div>
    </template>

    <!-- 首次加载使用整页状态；已有列表时刷新保留数据，由表格自身显示 loading，减少布局跳动。 -->
    <PageState
      v-if="emptyLoading"
      state="loading"
      title="正在加载操作日志"
    />
    <PageState
      v-else-if="loadError"
      state="error"
      title="操作日志加载失败"
      :description="loadError"
      @retry="retryLoad"
    />
    <PageState
      v-else-if="logs.length === 0"
      state="empty"
      title="暂无符合条件的操作日志"
      description="可以调整时间范围、操作人或业务模块后重新查询。"
    />
    <template v-else>
      <!-- 桌面端使用表格，移动端使用卡片，两者引用同一份 logs 数据和操作处理函数。 -->
      <div class="desktop-results">
        <el-table
          v-loading="loading"
          :data="logs"
          row-key="id"
          class="log-table"
          aria-label="操作日志列表"
        >
          <el-table-column label="操作时间" width="176">
            <template #default="{ row }">
              {{ formatShanghaiTime(row.created_at) }}
            </template>
          </el-table-column>
          <el-table-column label="操作人" width="118">
            <template #default="{ row }">
              {{ actorLabel(row.user_id) }}
            </template>
          </el-table-column>
          <el-table-column label="业务模块" width="128">
            <template #default="{ row }">
              {{ moduleLabel(row.module) }}
            </template>
          </el-table-column>
          <el-table-column label="操作内容" min-width="240">
            <template #default="{ row }">
              <span class="operation-name">{{ operationLabel(row.operation) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="结果" width="112">
            <template #default="{ row }">
              <StatusTag
                :label="resultText(row.result)"
                :tone="isSuccessResult(row.result) ? 'success' : 'danger'"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="104" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row.id)">
                查看详情
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <div v-loading="loading" class="mobile-results">
        <article
          v-for="row in logs"
          :key="row.id"
          class="log-card"
        >
          <div class="log-card__top">
            <time>{{ formatShanghaiTime(row.created_at) }}</time>
            <StatusTag
              :label="resultText(row.result)"
              :tone="isSuccessResult(row.result) ? 'success' : 'danger'"
            />
          </div>
          <h3>{{ operationLabel(row.operation) }}</h3>
          <p>{{ moduleLabel(row.module) }} · {{ actorLabel(row.user_id) }}</p>
          <el-button plain @click="openDetail(row.id)">查看详情</el-button>
        </article>
      </div>
    </template>

    <template v-if="!loadError && loaded" #footer>
      <el-pagination
        :current-page="page"
        :page-size="size"
        :page-sizes="PAGE_SIZE_OPTIONS"
        :total="total"
        :pager-count="5"
        layout="total, sizes, prev, pager, next"
        background
        @current-change="handlePageChange"
        @size-change="handleSizeChange"
      />
    </template>
  </AdminListPage>

  <!--
    详情抽屉按需加载单条记录。
    params 始终以纯文本 pre 输出，绝不解码成 HTML；trace_id 提供一键复制便于查服务端日志。
  -->
  <el-drawer
    v-model="detailVisible"
    title="操作日志详情"
    size="min(720px, 100vw)"
    destroy-on-close
  >
    <PageState
      v-if="detailLoading"
      state="loading"
      title="正在加载日志详情"
    />
    <PageState
      v-else-if="detailError"
      state="error"
      title="日志详情加载失败"
      :description="detailError"
      @retry="retryDetail"
    />
    <div v-else-if="detail" class="detail-panel">
      <section class="detail-summary">
        <div>
          <p>{{ moduleLabel(detail.module) }}</p>
          <h2>{{ operationLabel(detail.operation) }}</h2>
          <span>{{ actorLabel(detail.user_id) }} · {{ formatShanghaiTime(detail.created_at) }}</span>
        </div>
        <StatusTag
          :label="resultText(detail.result)"
          :tone="isSuccessResult(detail.result) ? 'success' : 'danger'"
        />
      </section>

      <section class="detail-section">
        <h3>操作信息</h3>
        <dl class="detail-grid">
          <div>
            <dt>操作时间</dt>
            <dd>{{ formatShanghaiTime(detail.created_at) }}</dd>
          </div>
          <div>
            <dt>操作人</dt>
            <dd>{{ actorLabel(detail.user_id) }}</dd>
          </div>
          <div>
            <dt>业务模块</dt>
            <dd>
              {{ moduleLabel(detail.module) }}
              <small>{{ detail.module }}</small>
            </dd>
          </div>
          <div>
            <dt>操作名称</dt>
            <dd>
              {{ operationLabel(detail.operation) }}
              <small>{{ detail.operation }}</small>
            </dd>
          </div>
          <div>
            <dt>日志 ID</dt>
            <dd><code>{{ detail.id }}</code></dd>
          </div>
          <div>
            <dt>执行结果</dt>
            <dd>{{ resultText(detail.result) }}</dd>
          </div>
        </dl>
      </section>

      <section class="detail-section">
        <h3>请求信息</h3>
        <dl class="detail-grid">
          <div>
            <dt>请求方法</dt>
            <dd>{{ formatText(detail.request_method) }}</dd>
          </div>
          <div>
            <dt>客户端 IP</dt>
            <dd>{{ formatText(detail.ip) }}</dd>
          </div>
          <div class="detail-grid__wide">
            <dt>请求路径</dt>
            <dd><code>{{ formatText(detail.request_uri) }}</code></dd>
          </div>
          <div>
            <dt>耗时</dt>
            <dd>{{ formatDuration(detail.duration_ms) }}</dd>
          </div>
          <div>
            <dt>请求追踪号</dt>
            <dd class="detail-trace">
              <code>{{ formatText(detail.trace_id) }}</code>
              <el-button
                v-if="detail.trace_id"
                link
                type="primary"
                @click="copyTraceId(detail.trace_id)"
              >
                复制追踪号
              </el-button>
            </dd>
          </div>
        </dl>
      </section>

      <section class="params-section" aria-labelledby="operation-log-params-title">
        <div class="params-section__heading">
          <h3 id="operation-log-params-title">请求参数</h3>
          <span>只读脱敏内容</span>
        </div>
        <pre class="params-view">{{ formattedParams }}</pre>
      </section>
    </div>
  </el-drawer>
</template>

<style scoped>
.full-width {
  width: 100%;
}

.log-filters {
  display: grid;
  grid-template-columns: minmax(300px, 1.7fr) minmax(150px, 0.8fr) minmax(170px, 0.9fr) auto;
  gap: var(--space-3);
  align-items: end;
}

.log-filter {
  display: grid;
  min-width: 0;
  gap: var(--space-1);
}

.log-filter > span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
}

.log-filter__actions {
  display: flex;
  gap: var(--space-2);
  align-items: center;
}

.log-filter :deep(.el-input__wrapper),
.log-filter :deep(.el-select__wrapper),
.log-filter :deep(.el-range-editor.el-input__wrapper) {
  min-height: 44px;
}

.log-filter__actions :deep(.el-button) {
  min-height: 44px;
}

.log-filters__more {
  display: grid;
  grid-column: 1 / -1;
  grid-template-columns: repeat(4, minmax(150px, 1fr));
  gap: var(--space-3);
  padding-top: var(--space-1);
  border-top: 1px solid var(--color-border-light);
}

.desktop-results {
  min-width: 0;
}

.mobile-results {
  display: none;
}

.log-table {
  width: 100%;
  --el-table-border-color: var(--color-border-light);
  --el-table-header-bg-color: var(--color-bg-subtle);
  --el-table-row-hover-bg-color: var(--color-bg-subtle);
  --el-table-header-text-color: var(--color-text-secondary);
  --el-table-text-color: var(--color-text-primary);
}

.log-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}

.log-table :deep(th.el-table__cell) {
  height: 48px;
  font-weight: var(--font-weight-semibold);
}

.log-table :deep(td.el-table__cell) {
  height: 64px;
  vertical-align: middle;
}

.log-table :deep(.el-button) {
  min-height: 44px;
}

.operation-name {
  color: var(--color-text-primary);
  font-weight: var(--font-weight-regular);
}

.log-card {
  display: grid;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.log-card__top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.log-card__top time {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums;
}

.log-card h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.log-card p {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.log-card > .el-button {
  width: 100%;
  min-height: 44px;
}

.detail-panel code {
  overflow-wrap: anywhere;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}

.detail-summary {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.detail-summary p,
.detail-summary h2,
.detail-summary span {
  margin: 0;
}

.detail-summary p {
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
}

.detail-summary h2 {
  margin-top: var(--space-1);
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

.detail-summary span {
  display: block;
  margin-top: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.detail-section {
  display: grid;
  gap: var(--space-3);
}

.detail-section h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-semibold);
}

.detail-panel {
  display: grid;
  gap: var(--space-5);
}

.detail-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-3);
  margin: 0;
}

.detail-grid > div {
  display: grid;
  min-width: 0;
  gap: var(--space-1);
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
}

.detail-grid dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.detail-grid dd {
  min-width: 0;
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.detail-grid dd small {
  display: block;
  margin-top: 2px;
  color: var(--color-text-muted);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 11px;
}

.detail-grid__wide {
  grid-column: 1 / -1;
}

.detail-trace {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
}

.params-section {
  display: grid;
  gap: var(--space-2);
}

.params-section__heading {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-3);
}

.params-section__heading h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.params-section__heading span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.params-view {
  min-height: 120px;
  max-height: 52vh;
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  margin: 0;
  color: var(--color-text-primary);
  background: var(--color-bg-subtle);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  line-height: 1.65;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

:deep(.el-pagination) {
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

@media (max-width: 1100px) {
  .log-filters {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .log-filter--range,
  .log-filter__actions {
    grid-column: 1 / -1;
  }

  .log-filter__actions {
    justify-content: flex-end;
  }

  .log-filters__more {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 820px) {
  .desktop-results {
    display: none;
  }

  .mobile-results {
    display: grid;
    gap: var(--space-3);
  }
}

@media (max-width: 640px) {
  .log-filters {
    grid-template-columns: 1fr;
  }

  .log-filter--range,
  .log-filter__actions {
    grid-column: auto;
  }

  .log-filters__more {
    grid-template-columns: 1fr;
  }

  .log-filter--range :deep(.el-range-editor.el-input__wrapper) {
    display: grid;
    width: 100%;
    max-width: 100%;
    min-width: 0;
    grid-template-columns: 18px minmax(0, 1fr) 18px minmax(0, 1fr) 16px;
    column-gap: 2px;
    box-sizing: border-box;
    padding-right: 4px;
    padding-left: 8px;
  }

  .log-filter--range :deep(.el-range__icon) {
    grid-column: 1;
    width: 18px;
    margin-right: 0;
  }

  .log-filter--range :deep(.el-range-input) {
    width: 100%;
    min-width: 0;
    font-size: 12px;
    text-align: center;
  }

  .log-filter--range :deep(.el-range-separator) {
    width: auto;
    flex: none;
    padding: 0;
    font-size: 12px;
  }

  .log-filter--range :deep(.el-range__close-icon) {
    grid-column: 5;
    width: 16px;
    margin: 0;
  }

  .log-filter__actions {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    align-items: stretch;
  }

  .log-filter__actions .el-button {
    width: 100%;
    margin-left: 0;
  }

  .log-filter__actions .el-button:last-child {
    grid-column: 1 / -1;
  }

  .detail-grid {
    grid-template-columns: 1fr;
  }

  .detail-grid__wide {
    grid-column: auto;
  }

  .detail-summary {
    align-items: flex-start;
    flex-direction: column;
  }

  :deep(.el-pagination) {
    width: 100%;
    flex-wrap: nowrap;
    justify-content: center;
    gap: 2px;
  }

  :deep(.el-pager li),
  :deep(.btn-prev),
  :deep(.btn-next) {
    min-width: 28px;
    margin: 0;
  }

  :deep(.el-pagination__total),
  :deep(.el-pagination__sizes) {
    display: none;
  }
}
</style>
