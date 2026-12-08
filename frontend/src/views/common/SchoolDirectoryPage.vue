<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { listSchools } from '../../api/organization'
import { getErrorMessage } from '../../api/adminRbac'
import type { SchoolItem, SchoolListQuery } from '../../types/organization'
import { useContextualReturn } from '../../composables/useContextualReturn'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import FilterPanel from '../../components/common/FilterPanel.vue'

const { returnLabel, handleReturn } = useContextualReturn({
  defaultLabel: '返回账号中心',
  defaultFallback: '/',
  matchesPrevious: (path) => path === '/',
})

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
    loadError.value = getErrorMessage(error, '学校列表加载失败')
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
  <main class="school-page">
    <PageHeader
      class="school-header"
      eyebrow="School directory"
      title="学校目录"
      subtitle="仅展示已启用且省份有效的学校。"
      :show-back="true"
      :back-label="returnLabel"
      @back="handleReturn"
    />

    <FilterPanel title="筛选条件" aria-label="学校目录筛选" :loading="loading" :disabled="loading">
      <template #actions>
        <el-button type="primary" :disabled="loading" @click="handleSearch">查询</el-button>
        <el-button :disabled="loading" @click="handleReset">重置</el-button>
      </template>
      <el-form :inline="true" class="filter-form" @submit.prevent>
        <el-form-item label="省份编码">
          <el-input v-model="filters.province_code" placeholder="如 510000" clearable @keyup.enter="handleSearch" />
        </el-form-item>
        <el-form-item label="关键字">
          <el-input v-model="filters.keyword" placeholder="学校名称或编码" clearable @keyup.enter="handleSearch" />
        </el-form-item>
      </el-form>
    </FilterPanel>

    <el-card class="result-card" shadow="never">
      <PageState v-if="initialLoading" state="loading" title="正在加载学校目录" />
      <PageState v-else-if="loadError" state="error" title="学校目录加载失败" :description="loadError" @retry="retryLoad" />
      <PageState v-else-if="schools.length === 0" state="empty" title="暂无学校数据" description="当前筛选条件下没有匹配学校。可以清空筛选后重试。">
        <template #actions><el-button :disabled="loading" @click="handleReset">清空筛选</el-button></template>
      </PageState>
      <template v-else>
        <div class="table-wrap">
          <el-table v-loading="loading" :data="schools" border row-key="id">
            <el-table-column prop="school_code" label="学校编码" min-width="160" />
            <el-table-column prop="school_name" label="学校名称" min-width="220" />
            <el-table-column prop="province_code" label="省份编码" width="120" />
            <el-table-column prop="province_name" label="省份" min-width="130" />
          </el-table>
        </div>
        <div class="pagination-bar">
          <el-pagination v-model:current-page="page" v-model:page-size="size" :page-sizes="[20, 50, 100]" :total="total" :disabled="loading" layout="total, sizes, prev, pager, next" background @current-change="loadSchools" @size-change="handleSearch" />
        </div>
      </template>
    </el-card>
  </main>
</template>

<style scoped>
.school-page { display: grid; gap: var(--space-4); min-height: 100vh; padding: var(--space-6) clamp(var(--space-4), 4vw, var(--space-8)); background: var(--color-bg-page); }
.school-header, .filter-panel, .result-card { width: 100%; max-width: 1180px; margin: 0 auto; }
.result-card { border-color: var(--color-border); border-radius: var(--radius-lg); }
.result-card :deep(.page-state .el-button) { min-width: 44px; min-height: 44px; }
.filter-form { min-width: 0; margin: 0; }

@media (max-width: 1023px) {
  .filter-panel :deep(.filter-panel__header) {
    flex-wrap: wrap;
  }

  .filter-panel :deep(.filter-panel__actions) {
    flex: 1 1 100%;
    justify-content: flex-start;
  }
}
.table-wrap { overflow-x: auto; }

.table-wrap :deep(.el-table) { min-width: 720px; }
.pagination-bar { display: flex; justify-content: flex-end; margin-top: var(--space-4); }
@media (max-width: 640px) {
  .school-page { padding: var(--space-4) var(--space-3); }
  .filter-form :deep(.el-form-item) { width: 100%; margin-right: 0; }
  .pagination-bar { justify-content: flex-start; overflow-x: auto; }
}
</style>
