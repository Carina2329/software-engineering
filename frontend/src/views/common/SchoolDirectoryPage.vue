<script setup lang="ts">
/**
 * 学校目录查询页：面向学生/教师等需要找学校的人，按省份和关键字分页浏览“可选学校”。
 *
 * 这里的 schools 不是全部组织，而是后端 SchoolService 过滤后的 SCHOOL 且启用且省份字典有效的学校；
 * 因此停用学校不会出现在选项里。filters 只在点击查询时转成请求参数，分页/筛选变化后重新拉取；
 * loading/loaded 区分首次骨架屏与刷新，loadError 单独展示失败并可重试，不把错误伪装成空目录。
 * 页面只读，不提供修改组织或审核归属的入口。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { listSchools } from '../../api/organization'
import type { SchoolItem, SchoolListQuery } from '../../types/organization'
import { getUserFacingError } from '../../utils/userFacingError'
import { CHINA_PROVINCE_OPTIONS, provinceLabel } from '../../utils/chinaProvinces'
import AdminListPage from '../../components/admin/AdminListPage.vue'
import PageState from '../../components/common/PageState.vue'
import FilterPanel from '../../components/common/FilterPanel.vue'

const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const schools = ref<SchoolItem[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const filters = reactive({
  keyword: '',
  province_code: '',
})

// 只有从未成功加载时的 loading 才显示整块骨架；已加载后的翻页保持旧内容，避免闪烁。
const initialLoading = computed(() => loading.value && !loaded.value)

const loadSchools = async (): Promise<void> => {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const query: SchoolListQuery = { page: page.value, size: size.value }
    if (filters.keyword.trim()) query.keyword = filters.keyword.trim()
    if (filters.province_code.trim()) query.province_code = filters.province_code.trim()
    const data = await listSchools(query)
    schools.value = data.items
    total.value = data.total
    loaded.value = true
  } catch (error) {
    loadError.value = getUserFacingError(error, '学校目录加载失败，请稍后重试')
  } finally {
    loading.value = false
    loaded.value = true
  }
}

const handleSearch = (): void => {
  page.value = 1
  void loadSchools()
}

const handleReset = (): void => {
  filters.keyword = ''
  filters.province_code = ''
  page.value = 1
  void loadSchools()
}

const retryLoad = (): void => {
  loaded.value = false
  void loadSchools()
}

onMounted(loadSchools)
</script>

<template>
  <AdminListPage
    title="学校目录"
    subtitle="查看平台内的学校及其所属省份。"
  >
    <template #filters>
      <FilterPanel
        embedded
        aria-label="学校目录筛选"
        :loading="loading"
        :disabled="loading"
      >
        <template #actions>
          <el-button type="primary" :disabled="loading" @click="handleSearch">查询</el-button>
          <el-button :disabled="loading" @click="handleReset">重置</el-button>
        </template>
        <el-form :inline="true" class="filter-form" @submit.prevent>
          <el-form-item label="省份">
            <el-select
              v-model="filters.province_code"
              placeholder="全部省份"
              clearable
              filterable
              class="province-select"
            >
              <el-option
                v-for="province in CHINA_PROVINCE_OPTIONS"
                :key="province.value"
                :label="province.label"
                :value="province.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="关键字">
            <el-input
              v-model="filters.keyword"
              placeholder="学校名称或编码"
              clearable
              @keyup.enter="handleSearch"
            />
          </el-form-item>
        </el-form>
      </FilterPanel>
    </template>

    <PageState v-if="initialLoading" state="loading" title="正在加载学校目录" />
    <PageState
      v-else-if="loadError"
      state="error"
      title="学校目录加载失败"
      :description="loadError"
      @retry="retryLoad"
    />
    <PageState
      v-else-if="schools.length === 0"
      state="empty"
      title="暂无学校数据"
      description="当前筛选条件下没有匹配学校，可以清空筛选后重试。"
    >
      <template #actions>
        <el-button :disabled="loading" @click="handleReset">清空筛选</el-button>
      </template>
    </PageState>
    <template v-else>
      <div class="desktop-table table-wrap">
        <el-table v-loading="loading" :data="schools" border row-key="id">
          <el-table-column prop="school_name" label="学校名称" min-width="240" />
          <el-table-column prop="school_code" label="学校编码" min-width="170" />
          <el-table-column label="所属省份" min-width="150">
            <template #default="{ row }">{{ row.province_name || provinceLabel(row.province_code) }}</template>
          </el-table-column>
        </el-table>
      </div>

      <ul class="mobile-card-list" aria-label="学校列表">
        <li v-for="school in schools" :key="school.id" class="mobile-card">
          <strong>{{ school.school_name }}</strong>
          <dl>
            <div><dt>学校编码</dt><dd>{{ school.school_code }}</dd></div>
            <div><dt>所属省份</dt><dd>{{ school.province_name || provinceLabel(school.province_code) }}</dd></div>
          </dl>
        </li>
      </ul>
    </template>

    <template v-if="!initialLoading && !loadError && schools.length > 0" #footer>
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :page-sizes="[20, 50, 100]"
        :total="total"
        :disabled="loading"
        layout="total, sizes, prev, pager, next"
        background
        @current-change="loadSchools"
        @size-change="handleSearch"
      />
    </template>
  </AdminListPage>
</template>

<style scoped>
.filter-form { min-width: 0; margin: 0; }
.province-select { width: 180px; }
.desktop-table { min-width: 0; }
.table-wrap { overflow-x: auto; }
.mobile-card-list { display: none; gap: var(--space-3); padding: 0; margin: 0; list-style: none; }
.mobile-card { display: grid; min-width: 0; gap: var(--space-3); padding: var(--space-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-bg-surface); }
.mobile-card > strong { color: var(--color-text-primary); overflow-wrap: anywhere; }
.mobile-card dl { display: grid; gap: var(--space-2); margin: 0; }
.mobile-card dl > div { display: grid; grid-template-columns: 78px minmax(0, 1fr); gap: var(--space-3); }
.mobile-card dt { color: var(--color-text-muted); font-size: var(--font-size-xs); }
.mobile-card dd { min-width: 0; margin: 0; color: var(--color-text-primary); font-size: var(--font-size-sm); overflow-wrap: anywhere; }
@media (max-width: 900px) {
  .desktop-table { display: none; }
  .mobile-card-list { display: grid; }
}
@media (max-width: 640px) {
  .filter-form :deep(.el-form-item) { width: 100%; margin-right: 0; }
  .province-select { width: 100%; }
  .el-pagination { flex-wrap: wrap; justify-content: flex-start; }
  .el-pagination :deep(.el-pagination__sizes) { display: none; }
}
</style>
