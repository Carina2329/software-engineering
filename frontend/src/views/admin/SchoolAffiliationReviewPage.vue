<script setup lang="ts">
/**
 * 学校归属审核页：列出待审核/已确认/已驳回的用户申请，并由管理员通过或驳回。
 *
 * 【权限与范围】canReview 控制审核动作是否可用；isPlatformAdmin 影响界面上的筛选/说明。
 * 页面展示的 items 已由后端按管理员数据范围过滤：学校管理员只看到本校申请，平台管理员看全部。
 * 前端传入筛选条件不会扩大这个范围，后端指定别校会直接拒绝。
 *
 * 【审核表单】打开 reviewTarget 后填写 decision 和 reason；REJECT 必填原因，APPROVE 可选。
 * reviewFormRef 做必填校验，提交携带目标用户 version 做乐观锁；成功后清空表单、关闭弹窗并刷新列表；
 * 若学校在审核时已停用/省份失效，APPROVE 会被后端拒绝，管理员可以 REJECT 清理该待审申请。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import {
  listSchoolAffiliations,
  listSchools,
  reviewSchoolAffiliation,
} from '../../api/organization'
import { getUserFacingError } from '../../utils/userFacingError'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import { useAuthStore } from '../../stores/auth'
import AdminListPage from '../../components/admin/AdminListPage.vue'
import FilterPanel from '../../components/common/FilterPanel.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import {
  AFFILIATION_STATUS_LABELS,
} from '../../types/organization'
import type {
  SchoolAffiliationDecision,
  SchoolAffiliationItem,
  SchoolAffiliationListQuery,
  SchoolAffiliationStatus,
  SchoolItem,
} from '../../types/organization'

const auth = useAuthStore()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
// 菜单权限只决定按钮显示；后端审核接口另有 @PreAuthorize + 学校数据范围 + PENDING/version 校验。
const canReview = computed(() => hasPermission('school:affiliation:review'))
const isPlatformAdmin = computed(
  () => auth.hasRole('ADMIN') && hasPermission('school:affiliation:list'),
)

const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const schoolsError = ref('')
const reviewLoading = ref(false)
const items = ref<SchoolAffiliationItem[]>([])
const schools = ref<SchoolItem[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
// 首次真实加载显示骨架，后续翻页/筛选使用已有列表 + loading 状态，避免布局跳动。
const initialLoading = computed(() => loading.value && !loaded.value)
const reviewVisible = ref(false)
const reviewTarget = ref<SchoolAffiliationItem | null>(null)
const reviewFormRef = ref<FormInstance>()

const filters = reactive<{
  status: SchoolAffiliationStatus
  school_id: string
  keyword: string
}>({
  status: 'PENDING',
  school_id: '',
  keyword: '',
})
const emptyTitle = computed(
  () => filters.status === 'PENDING' ? '没有待审核申请' : '没有符合条件的申请',
)

const reviewForm = reactive<{
  decision: SchoolAffiliationDecision
  reason: string
  version: number
}>({
  decision: 'APPROVE',
  reason: '',
  version: 0,
})

const reviewRules: FormRules = {
  reason: [
    {
      validator: (_rule, value: string, callback) => {
        if (reviewForm.decision === 'REJECT' && !value.trim()) {
          callback(new Error('驳回时必须填写原因'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
}

const loadAffiliations = async (): Promise<void> => {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const query: SchoolAffiliationListQuery = {
      status: filters.status,
      page: page.value,
      size: size.value,
    }
    if (filters.school_id) query.school_id = filters.school_id
    if (filters.keyword.trim()) query.keyword = filters.keyword.trim()
    const data = await listSchoolAffiliations(query)
    items.value = data.items
    total.value = data.total
    loaded.value = true
  } catch (error) {
    loadError.value = getUserFacingError(error, '学校归属申请加载失败，请稍后重试')
  } finally {
    loading.value = false
    loaded.value = true
  }
}

const loadSchools = async (): Promise<void> => {
  if (!isPlatformAdmin.value) return
  schoolsError.value = ''
  try {
    const data = await listSchools({ page: 1, size: 100 })
    schools.value = data.items
  } catch (error) {
    schoolsError.value = getUserFacingError(error, '学校选项加载失败，请稍后重试')
  }
}

const retryLoad = (): void => {
  if (loading.value) return
  loaded.value = false
  void loadAffiliations()
}

const handleSearch = (): void => {
  page.value = 1
  void loadAffiliations()
}

const handleReset = (): void => {
  filters.status = 'PENDING'
  filters.school_id = ''
  filters.keyword = ''
  page.value = 1
  void loadAffiliations()
}

const openReview = (
  row: SchoolAffiliationItem,
  decision: SchoolAffiliationDecision,
): void => {
  reviewTarget.value = row
  reviewForm.decision = decision
  reviewForm.reason = ''
  reviewForm.version = row.version
  reviewVisible.value = true
}

const handleReview = async (): Promise<void> => {
  if (!reviewTarget.value) return
  const valid = await reviewFormRef.value?.validate().catch(() => false)
  if (!valid) return
  reviewLoading.value = true
  try {
    const result = await reviewSchoolAffiliation(reviewTarget.value.user_id, {
      decision: reviewForm.decision,
      reason: reviewForm.reason.trim() || null,
      version: reviewForm.version,
    })
    const row = items.value.find((item) => item.user_id === result.user_id)
    if (row) {
      row.status = result.status
      row.version = result.version
      row.review_reason = reviewForm.reason.trim() || null
    }
    reviewVisible.value = false
    ElMessage.success(reviewForm.decision === 'APPROVE' ? '学校归属已通过' : '学校归属已驳回')
    await loadAffiliations()
  } catch (error) {
    ElMessage.error(getUserFacingError(error, '学校归属审核失败，请稍后重试'))
  } finally {
    reviewLoading.value = false
  }
}

const formatTime = (value: string): string =>
  value ? new Date(value).toLocaleString('zh-CN') : '-'

const affiliationStatusTone = (
  status: SchoolAffiliationStatus,
): 'success' | 'warning' | 'danger' => {
  if (status === 'VERIFIED') return 'success'
  if (status === 'REJECTED') return 'danger'
  return 'warning'
}

onMounted(() => {
  void loadAffiliations()
  void loadSchools()
  void ensureCurrentMenus().catch(() => undefined)
})
</script>

<template>
  <AdminListPage
    title="学校归属审核"
    subtitle="审核学生提交的学校归属申请。"
  >
    <template #filters>
      <FilterPanel
        embedded
        aria-label="学校归属审核筛选"
        :loading="loading"
        :disabled="loading"
      >
        <template #actions>
          <el-button type="primary" :disabled="loading" @click="handleSearch">查询</el-button>
          <el-button :disabled="loading" @click="handleReset">重置</el-button>
        </template>
        <el-form :inline="true" class="filter-form" @submit.prevent>
          <el-form-item label="状态">
            <el-select v-model="filters.status" class="filter-select">
              <el-option
                v-for="(label, value) in AFFILIATION_STATUS_LABELS"
                :key="value"
                :label="label"
                :value="value"
              />
            </el-select>
          </el-form-item>
          <el-form-item v-if="isPlatformAdmin" label="学校">
            <el-select
              v-model="filters.school_id"
              placeholder="全部学校"
              clearable
              filterable
              class="school-select"
            >
              <el-option
                v-for="school in schools"
                :key="school.id"
                :label="school.school_name"
                :value="school.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="关键字">
            <el-input
              v-model="filters.keyword"
              placeholder="账号、姓名或学号"
              clearable
              @keyup.enter="handleSearch"
            />
          </el-form-item>
        </el-form>
        <el-alert
          v-if="schoolsError"
          :title="schoolsError"
          type="warning"
          :closable="false"
          show-icon
          class="filter-alert"
        />
      </FilterPanel>
    </template>

    <PageState v-if="initialLoading" state="loading" title="正在加载学校归属申请" />
    <PageState
      v-else-if="loadError"
      state="error"
      title="学校归属申请加载失败"
      :description="loadError"
      @retry="retryLoad"
    />
    <PageState
      v-else-if="items.length === 0"
      state="empty"
      :title="emptyTitle"
      description="当前没有符合条件的学校归属申请。"
    />
    <template v-else>
      <div class="desktop-table table-wrap">
        <el-table v-loading="loading" :data="items" border row-key="user_id">
          <el-table-column label="申请人" min-width="130">
            <template #default="{ row }">
              <div class="applicant-cell">
                <strong>{{ row.real_name || row.username }}</strong>
                <span>{{ row.username }} · {{ row.student_no || '未填写学号' }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="school_name" label="学校" min-width="120" />
          <el-table-column label="状态" width="70">
            <template #default="{ row }">
              <StatusTag
                :label="AFFILIATION_STATUS_LABELS[row.status as SchoolAffiliationStatus]"
                :tone="affiliationStatusTone(row.status)"
              />
            </template>
          </el-table-column>
          <el-table-column label="提交时间" min-width="130">
            <template #default="{ row }">{{ formatTime(row.submitted_at) }}</template>
          </el-table-column>
          <el-table-column prop="review_reason" label="审核说明" min-width="110">
            <template #default="{ row }">{{ row.review_reason || '-' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="130" fixed="right">
            <template #default="{ row }">
              <template v-if="canReview && row.status === 'PENDING'">
                <el-button link type="success" @click="openReview(row, 'APPROVE')">
                  通过
                </el-button>
                <el-button link type="danger" @click="openReview(row, 'REJECT')">
                  驳回
                </el-button>
              </template>
              <span v-else class="readonly-text">
                {{ row.status === 'PENDING' ? '只读' : '已处理' }}
              </span>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <ul class="mobile-card-list" aria-label="学校归属申请列表">
        <li v-for="row in items" :key="row.user_id" class="mobile-card">
          <div class="mobile-card__heading">
            <div>
              <strong>{{ row.real_name }}</strong>
              <span>{{ row.username }}</span>
            </div>
            <StatusTag
              :label="AFFILIATION_STATUS_LABELS[row.status as SchoolAffiliationStatus]"
              :tone="affiliationStatusTone(row.status)"
            />
          </div>
          <dl>
            <div><dt>学校</dt><dd>{{ row.school_name }}</dd></div>
            <div><dt>学号</dt><dd>{{ row.student_no || '-' }}</dd></div>
            <div><dt>提交时间</dt><dd>{{ formatTime(row.submitted_at) }}</dd></div>
            <div v-if="row.review_reason"><dt>审核说明</dt><dd>{{ row.review_reason }}</dd></div>
          </dl>
          <div v-if="canReview && row.status === 'PENDING'" class="mobile-card__actions">
            <el-button type="success" plain @click="openReview(row, 'APPROVE')">通过</el-button>
            <el-button type="danger" plain @click="openReview(row, 'REJECT')">驳回</el-button>
          </div>
          <span v-else-if="row.status !== 'PENDING'" class="readonly-text">已处理</span>
          <span v-else class="readonly-text">只读</span>
        </li>
      </ul>
    </template>

    <template v-if="!initialLoading && !loadError && items.length > 0" #footer>
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :page-sizes="[20, 50, 100]"
        :total="total"
        :disabled="loading"
        layout="total, sizes, prev, pager, next"
        background
        @current-change="loadAffiliations"
        @size-change="handleSearch"
      />
    </template>

    <el-dialog
      v-model="reviewVisible"
      :title="reviewForm.decision === 'APPROVE' ? '通过学校归属' : '驳回学校归属'"
      width="min(520px, 94vw)"
      top="6vh"
      destroy-on-close
    >
      <el-alert
        v-if="reviewTarget"
        :type="reviewForm.decision === 'APPROVE' ? 'success' : 'warning'"
        :closable="false"
        :title="`${reviewTarget.real_name}（${reviewTarget.username}）→ ${reviewTarget.school_name}`"
      />
      <el-form
        ref="reviewFormRef"
        :model="reviewForm"
        :rules="reviewRules"
        label-position="top"
        class="review-form"
      >
        <el-form-item v-if="reviewForm.decision === 'REJECT'" label="驳回原因" prop="reason">
          <el-input
            v-model="reviewForm.reason"
            type="textarea"
            :rows="4"
            maxlength="500"
            show-word-limit
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="reviewVisible = false">取消</el-button>
        <el-button
          :type="reviewForm.decision === 'APPROVE' ? 'success' : 'danger'"
          :loading="reviewLoading"
          @click="handleReview"
        >
          {{ reviewForm.decision === 'APPROVE' ? '确认通过' : '确认驳回' }}
        </el-button>
      </template>
    </el-dialog>
  </AdminListPage>
</template>

<style scoped>
.filter-form { width: 100%; min-width: 0; margin: 0; }
.filter-select { width: 130px; }
.school-select { width: 220px; }
.filter-alert { margin-top: var(--space-3); }
.desktop-table { min-width: 0; }
.table-wrap { max-width: 100%; overflow-x: auto; }
.table-wrap :deep(.el-table) { min-width: 700px; }
.table-wrap :deep(.el-button.is-link) { min-width: 44px; min-height: 44px; }
.applicant-cell { display: grid; min-width: 0; gap: 2px; }
.applicant-cell strong { color: var(--color-text-primary); overflow-wrap: anywhere; }
.applicant-cell span { color: var(--color-text-muted); font-size: var(--font-size-xs); overflow-wrap: anywhere; }

.review-form {
  margin-top: 18px;
}

.readonly-text {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.mobile-card-list { display: none; gap: var(--space-3); padding: 0; margin: 0; list-style: none; }
.mobile-card { display: grid; min-width: 0; gap: var(--space-3); padding: var(--space-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-bg-surface); }
.mobile-card__heading { display: flex; min-width: 0; align-items: flex-start; justify-content: space-between; gap: var(--space-3); }
.mobile-card__heading > div { display: grid; min-width: 0; gap: var(--space-1); }
.mobile-card__heading strong { color: var(--color-text-primary); overflow-wrap: anywhere; }
.mobile-card__heading span { color: var(--color-text-muted); font-size: var(--font-size-xs); overflow-wrap: anywhere; }
.mobile-card dl { display: grid; gap: var(--space-2); margin: 0; }
.mobile-card dl > div { display: grid; grid-template-columns: 78px minmax(0, 1fr); gap: var(--space-3); }
.mobile-card dt { color: var(--color-text-muted); font-size: var(--font-size-xs); }
.mobile-card dd { min-width: 0; margin: 0; color: var(--color-text-primary); font-size: var(--font-size-sm); overflow-wrap: anywhere; }
.mobile-card__actions { display: flex; gap: var(--space-2); padding-top: var(--space-3); border-top: 1px solid var(--color-border-light); }
.mobile-card__actions .el-button { flex: 1 1 0; }

@media (max-width: 900px) {
  .desktop-table { display: none; }
  .mobile-card-list { display: grid; }
}

@media (max-width: 640px) {
  .filter-form :deep(.el-form-item) { width: 100%; margin-right: 0; }
  .filter-select, .school-select { width: 100%; }
  .el-pagination { flex-wrap: wrap; justify-content: flex-start; }
  .el-pagination :deep(.el-pagination__sizes) { display: none; }
}
</style>
