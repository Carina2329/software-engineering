<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import {
  createContest,
  createContestIdempotencyKey,
  getContest,
  getContestErrorMessage,
  listContests,
  updateContest,
} from '../../api/contest'
import {
  getRecommendationErrorMessage,
  listContestCategories,
} from '../../api/recommendation'
import {
  CONTEST_LEVEL_LABELS,
  CONTEST_LEVEL_OPTIONS,
} from '../../types/contest'
import type {
  ContestCreateRequest,
  ContestItem,
  ContestLevel,
  ContestListQuery,
  ContestUpdateRequest,
} from '../../types/contest'
import type { DictionaryItem } from '../../types/recommendation'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import AdminWorkspaceHeader from '../../components/common/AdminWorkspaceHeader.vue'
import WorkspaceSurface from '../../components/common/WorkspaceSurface.vue'

interface ContestForm {
  contest_name: string
  series_code: string
  category: string
  level: ContestLevel
  organizer: string
  intro: string
  version: number
}

const router = useRouter()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
const canCreate = computed(() => hasPermission('contest:create'))
const canUpdate = computed(() => hasPermission('contest:update'))

const loading = ref(false)
const contests = ref<ContestItem[]>([])
/** 竞赛主档可选的分类完全来自 EP-009，管理员不能自由输入新分类。 */
const categories = ref<DictionaryItem[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const filters = reactive<{ level: ContestLevel | ''; keyword: string }>({
  level: '',
  keyword: '',
})

const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const saving = ref(false)
const formError = ref('')
const formRef = ref<FormInstance>()
const editingId = ref('')
const editingCategory = ref('')
const editingCategoryName = ref('')
const idempotencyKey = ref('')
const form = reactive<ContestForm>({
  contest_name: '',
  series_code: '',
  category: '',
  level: 'SCHOOL',
  organizer: '',
  intro: '',
  version: 0,
})
const rules: FormRules = {
  contest_name: [
    { required: true, message: '请输入竞赛名称', trigger: 'blur' },
    { max: 128, message: '竞赛名称不能超过 128 个字符', trigger: 'blur' },
  ],
  series_code: [
    { required: true, message: '请输入竞赛系列编码', trigger: 'blur' },
    {
      pattern: /^[A-Z0-9][A-Z0-9_-]{1,31}$/,
      message: '系列编码需为 2-32 位大写字母、数字、下划线或短横线',
      trigger: 'blur',
    },
  ],
  level: [{ required: true, message: '请选择竞赛级别', trigger: 'change' }],
  organizer: [{ max: 128, message: '主办方不能超过 128 个字符', trigger: 'blur' }],
  intro: [{ max: 1000, message: '简介不能超过 1000 个字符', trigger: 'blur' }],
}

/**
 * 加载启用中的竞赛分类字典。
 *
 * 分类决定实时推荐能否把不同竞赛系列归入同一兴趣范围；这里只提供选择能力，
 * 字典项本身仍由平台统一维护。
 */
const loadCategories = async (): Promise<void> => {
  try {
    categories.value = await listContestCategories()
  } catch (error) {
    ElMessage.error(getRecommendationErrorMessage(error, '竞赛分类加载失败'))
  }
}

const loadContests = async (): Promise<void> => {
  loading.value = true
  try {
    const query: ContestListQuery = {
      page: page.value,
      size: size.value,
      sort: '-created_at',
    }
    if (filters.level) query.level = filters.level
    if (filters.keyword.trim()) query.keyword = filters.keyword.trim()
    const data = await listContests(query)
    contests.value = data.items
    total.value = data.total
  } catch (error) {
    ElMessage.error(getContestErrorMessage(error, '竞赛列表加载失败'))
  } finally {
    loading.value = false
  }
}

const resetForm = (): void => {
  form.contest_name = ''
  form.series_code = ''
  form.category = ''
  form.level = 'SCHOOL'
  form.organizer = ''
  form.intro = ''
  form.version = 0
  editingCategory.value = ''
  editingCategoryName.value = ''
  formError.value = ''
  idempotencyKey.value = createContestIdempotencyKey()
}

const openCreate = (): void => {
  dialogMode.value = 'create'
  editingId.value = ''
  resetForm()
  dialogVisible.value = true
}

/**
 * 打开竞赛主档编辑。
 *
 * 历史竞赛可能没有分类，因此 category 允许为空；管理员补录后，已有浏览行为
 * 后续才能按该分类进入 Flink 偏好统计。
 */
const openEdit = async (row: ContestItem): Promise<void> => {
  dialogMode.value = 'edit'
  editingId.value = row.id
  resetForm()
  try {
    const detail = await getContest(row.id)
    form.contest_name = detail.contest_name
    form.series_code = detail.series_code
    form.category = detail.category ?? ''
    editingCategory.value = detail.category ?? ''
    editingCategoryName.value = detail.category_name ?? ''
    form.level = detail.level
    form.organizer = detail.organizer ?? ''
    form.intro = detail.intro ?? ''
    form.version = detail.version
    dialogVisible.value = true
  } catch (error) {
    ElMessage.error(getContestErrorMessage(error, '竞赛详情加载失败'))
  }
}

/**
 * 创建或更新竞赛主档。
 *
 * 新建竞赛必须选择分类。编辑时只有分类实际变化才放入 update payload，
 * 未分类历史数据不能因为表单重建而被无意覆盖。
 */
const submit = async (): Promise<void> => {
  if (!formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  if (dialogMode.value === 'create' && !form.category) {
    formError.value = '请选择竞赛分类'
    return
  }
  saving.value = true
  formError.value = ''
  try {
    if (dialogMode.value === 'create') {
      const payload: ContestCreateRequest = {
        contest_name: form.contest_name,
        level: form.level,
        series_code: form.series_code,
        category: form.category,
        organizer: form.organizer || undefined,
        intro: form.intro || undefined,
      }
      await createContest(payload, idempotencyKey.value)
      ElMessage.success('竞赛已创建')
    } else {
      const payload: ContestUpdateRequest = {
        contest_name: form.contest_name,
        level: form.level,
        series_code: form.series_code,
        organizer: form.organizer,
        intro: form.intro,
        version: form.version,
      }
      if (form.category !== editingCategory.value) {
        payload.category = form.category || null
      }
      await updateContest(
        editingId.value,
        payload,
        idempotencyKey.value,
      )
      ElMessage.success('竞赛主档已更新')
    }
    dialogVisible.value = false
    await loadContests()
  } catch (error) {
    formError.value = getContestErrorMessage(error, '保存竞赛失败')
  } finally {
    saving.value = false
  }
}

const openEditions = (row: ContestItem): void => {
  void router.push(`/admin/contests/${row.id}/editions`)
}

const handleSearch = (): void => {
  page.value = 1
  void loadContests()
}

const handleReset = (): void => {
  filters.level = ''
  filters.keyword = ''
  page.value = 1
  void loadContests()
}

onMounted(() => {
  void loadContests()
  void loadCategories()
  void ensureCurrentMenus().catch(() => undefined)
})
</script>

<template>
  <div class="contest-admin-page">
    <AdminWorkspaceHeader
      rounded
      title="竞赛与届次"
      description="维护竞赛信息，并进入具体届次配置时间、人数和赛题。"
    >
      <template v-if="canCreate" #actions>
        <el-button type="primary" @click="openCreate">创建竞赛</el-button>
      </template>
    </AdminWorkspaceHeader>

    <WorkspaceSurface padded aria-label="竞赛列表">
      <el-form :inline="true" class="filter-row" @submit.prevent>
        <el-form-item label="竞赛名称/主办方">
          <el-input
            v-model="filters.keyword"
            clearable
            placeholder="输入关键字"
            @keyup.enter="handleSearch"
          />
        </el-form-item>
        <el-form-item label="级别">
          <el-select v-model="filters.level" clearable placeholder="全部" class="level-select">
            <el-option
              v-for="option in CONTEST_LEVEL_OPTIONS"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleSearch">查询</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>

      <div class="desktop-results">
        <el-table v-loading="loading" :data="contests" row-key="id" class="contest-table">
          <el-table-column prop="contest_name" label="竞赛名称" min-width="220" />
          <el-table-column label="系列编码" min-width="180">
            <template #default="{ row }">
              <code class="series-code notranslate" translate="no">{{ row.series_code }}</code>
            </template>
          </el-table-column>
          <el-table-column label="级别" width="110">
            <template #default="{ row }">
              <el-tag effect="plain">{{ CONTEST_LEVEL_LABELS[row.level as ContestLevel] }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="分类" min-width="130">
            <template #default="{ row }">
              <el-tag v-if="row.category" effect="plain" type="success">
                {{ row.category_name || row.category }}
              </el-tag>
              <span v-else class="muted-category">未分类</span>
            </template>
          </el-table-column>
          <el-table-column prop="organizer" label="主办方" min-width="180">
            <template #default="{ row }">{{ row.organizer || '未填写' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="220" fixed="right">
            <template #default="{ row }">
              <el-button v-if="canUpdate" link type="primary" @click="openEdit(row)">编辑主档</el-button>
              <el-button link type="primary" @click="openEditions(row)">管理届次</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <div v-loading="loading" class="mobile-results">
        <article v-for="contest in contests" :key="contest.id" class="contest-card">
          <div class="contest-card__top">
            <div>
              <h3>{{ contest.contest_name }}</h3>
              <code class="series-code notranslate" translate="no">{{ contest.series_code }}</code>
            </div>
            <el-tag effect="plain">{{ CONTEST_LEVEL_LABELS[contest.level] }}</el-tag>
          </div>
          <dl>
            <div>
              <dt>分类</dt>
              <dd>
                <el-tag v-if="contest.category" effect="plain" type="success">
                  {{ contest.category_name || contest.category }}
                </el-tag>
                <span v-else class="muted-category">未分类</span>
              </dd>
            </div>
            <div>
              <dt>主办方</dt>
              <dd>{{ contest.organizer || '未填写' }}</dd>
            </div>
          </dl>
          <div class="contest-card__actions">
            <el-button v-if="canUpdate" plain @click="openEdit(contest)">编辑主档</el-button>
            <el-button type="primary" @click="openEditions(contest)">管理届次</el-button>
          </div>
        </article>
      </div>

      <div class="pagination-row">
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="size"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          background
          @current-change="loadContests"
          @size-change="handleSearch"
        />
      </div>
    </WorkspaceSurface>

    <el-dialog
      v-model="dialogVisible"
      :title="dialogMode === 'create' ? '创建竞赛' : '编辑竞赛主档'"
      width="560px"
      destroy-on-close
    >
      <el-alert
        v-if="formError"
        :title="formError"
        type="error"
        show-icon
        :closable="false"
        class="form-alert"
      />
      <el-form ref="formRef" :model="form" :rules="rules" label-width="92px">
        <el-form-item label="竞赛名称" prop="contest_name">
          <el-input v-model="form.contest_name" maxlength="128" show-word-limit />
        </el-form-item>
        <el-form-item label="系列编码" prop="series_code">
          <el-input
            v-model="form.series_code"
            class="notranslate"
            translate="no"
            maxlength="32"
            show-word-limit
            placeholder="例如 SOFTWARE_ENGINEERING"
          />
        </el-form-item>
        <el-form-item label="竞赛级别" prop="level">
          <el-select v-model="form.level" class="full-width">
            <el-option
              v-for="option in CONTEST_LEVEL_OPTIONS"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="竞赛分类">
          <el-select
            v-model="form.category"
            class="full-width"
            :clearable="!form.category"
            placeholder="请选择启用分类"
          >
            <el-option
              v-if="
                form.category
                && !categories.some((item) => item.value === form.category)
              "
              :label="editingCategoryName || form.category"
              :value="form.category"
            />
            <el-option
              v-for="item in categories"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <p class="field-hint">
            分类归属竞赛系列；新建时必须选择，历史未分类可后续补录。
          </p>
        </el-form-item>
        <el-form-item label="主办方" prop="organizer">
          <el-input v-model="form.organizer" maxlength="128" />
        </el-form-item>
        <el-form-item label="竞赛简介" prop="intro">
          <el-input
            v-model="form.intro"
            type="textarea"
            :rows="5"
            maxlength="1000"
            show-word-limit
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.contest-admin-page {
  display: grid;
  gap: var(--space-4);
  width: min(1320px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-4) var(--space-5) var(--space-6);
  box-sizing: border-box;
}

.filter-row {
  margin-bottom: 4px;
}

.filter-row :deep(.el-input__wrapper),
.filter-row :deep(.el-select__wrapper) {
  min-height: 44px;
}

.filter-row :deep(.el-button) {
  min-height: 44px;
}

.level-select {
  width: 140px;
}

.pagination-row {
  display: flex;
  justify-content: flex-end;
  margin-top: 18px;
}

.contest-table {
  width: 100%;
  --el-table-border-color: var(--color-border-light);
  --el-table-header-bg-color: var(--color-bg-subtle);
  --el-table-row-hover-bg-color: var(--color-bg-subtle);
  --el-table-header-text-color: var(--color-text-secondary);
  --el-table-text-color: var(--color-text-primary);
}

.contest-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}

.contest-table :deep(th.el-table__cell) {
  height: 48px;
  font-weight: var(--font-weight-semibold);
}

.contest-table :deep(td.el-table__cell) {
  height: 64px;
  vertical-align: middle;
}

.contest-table :deep(.el-button) {
  min-height: 44px;
}

.mobile-results {
  display: none;
}

.contest-card {
  display: grid;
  gap: var(--space-4);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.contest-card__top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.contest-card__top > div {
  display: grid;
  min-width: 0;
  gap: var(--space-1);
}

.contest-card h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  overflow-wrap: anywhere;
}

.contest-card dl {
  display: grid;
  gap: var(--space-3);
  margin: 0;
}

.contest-card dl div {
  display: grid;
  gap: var(--space-1);
}

.contest-card dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.contest-card dd {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.contest-card__actions {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-2);
}

.contest-card__actions :deep(.el-button) {
  width: 100%;
  min-height: 44px;
  margin-left: 0;
}

.full-width {
  width: 100%;
}

.form-alert {
  margin-bottom: 16px;
}

.series-code {
  color: #47665c;
  font-family: Consolas, monospace;
  font-size: 12px;
}

.muted-category {
  color: #9aa5a1;
  font-size: 12px;
}

.field-hint {
  margin: 6px 0 0;
  color: #8c9994;
  font-size: 11px;
  line-height: 1.5;
}

@media (max-width: 820px) {
  .contest-admin-page {
    gap: var(--space-3);
    padding: var(--space-3);
  }

  .desktop-results {
    display: none;
  }

  .mobile-results {
    display: grid;
    gap: var(--space-3);
  }

  .filter-row {
    display: grid;
    gap: var(--space-2);
  }

  .filter-row :deep(.el-form-item) {
    display: block;
    width: 100%;
    margin-right: 0;
    margin-bottom: var(--space-3);
  }

  .filter-row :deep(.el-form-item__content),
  .filter-row :deep(.el-input),
  .filter-row :deep(.el-select),
  .level-select {
    width: 100%;
  }

  .pagination-row {
    justify-content: center;
  }

  .pagination-row :deep(.el-pagination__total),
  .pagination-row :deep(.el-pagination__sizes) {
    display: none;
  }
}
</style>
