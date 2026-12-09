<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  getContest,
  getContestErrorMessage,
  listContestEditions,
  listContests,
} from '../../api/contest'
import {
  listContestCategories,
  listRecommendations,
} from '../../api/recommendation'
import {
  getSearchErrorMessage,
  listSearchSuggestions,
  searchContests,
} from '../../api/search'
import FilterPanel from '../../components/common/FilterPanel.vue'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import SearchResultCard from '../../components/search/SearchResultCard.vue'
import SearchSuggestInput from '../../components/search/SearchSuggestInput.vue'
import { useContextualReturn } from '../../composables/useContextualReturn'
import { useAuthStore } from '../../stores/auth'
import {
  CONTEST_LEVEL_LABELS,
  CONTEST_LEVEL_OPTIONS,
  EDITION_STATUS_LABELS,
  EDITION_VISIBILITY_LABELS,
  formatContestDateTime,
} from '../../types/contest'
import type {
  ContestDetail,
  ContestItem,
  ContestLevel,
  ContestListQuery,
  EditionItem,
} from '../../types/contest'
import type { PreferredCategory, RecommendedEdition } from '../../types/recommendation'
import type { DictionaryItem } from '../../types/recommendation'
import type {
  NextSearchAfter,
  SearchResultItem,
  SearchSuggestion,
} from '../../types/search'

type FilterLevel = ContestLevel | ''

interface SearchFilters {
  query: string
  level: FilterLevel
  category: string
}

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const { returnLabel, handleReturn } = useContextualReturn({
  defaultLabel: '返回首页',
  defaultFallback: '/',
  matchesPrevious: (path) => path === '/',
})

const filters = reactive<SearchFilters>({
  query: '',
  level: '',
  category: '',
})
// appliedFilters 是“本轮已经提交”的条件；filters 是输入框当前内容。
// 两者分开，避免用户只输入一个字符时就把普通浏览切为全文搜索。
const appliedFilters = reactive<SearchFilters>({
  query: '',
  level: '',
  category: '',
})
const categories = ref<DictionaryItem[]>([])

const browseLoading = ref(false)
const browseLoaded = ref(false)
const browseError = ref('')
const contests = ref<ContestItem[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(9)

/** EP-101 返回的当前偏好；为 null 时整个“为你推荐”区域不渲染。 */
const preferredCategory = ref<PreferredCategory | null>(null)
/** 后端已经按初步资格筛选并限制最多 3 条的届次推荐。 */
const recommendations = ref<RecommendedEdition[]>([])
const recommendationLoading = ref(false)

const drawerVisible = ref(false)
const drawerLoading = ref(false)
const selectedContest = ref<ContestDetail | null>(null)
const selectedEditions = ref<EditionItem[]>([])

const suggestions = ref<SearchSuggestion[]>([])
const suggestionLoading = ref(false)
const suggestionError = ref('')
// 防抖、取消和序号共同解决三类问题：
// 1. 每次输入都请求会造成请求风暴；
// 2. 旧请求继续执行会浪费网络；
// 3. 旧响应晚到可能覆盖新关键词的状态。
let suggestionSequence = 0
let suggestionTimer: ReturnType<typeof setTimeout> | null = null
let suggestionController: AbortController | null = null

const searchLoading = ref(false)
const searchLoaded = ref(false)
const searchError = ref('')
const results = ref<SearchResultItem[]>([])
const nextSearchAfter = ref<NextSearchAfter>(null)
const loadMoreLoading = ref(false)
const loadMoreError = ref('')
// 正式搜索同样需要取消旧请求和拒绝过期响应。
let searchController: AbortController | null = null
let searchSequence = 0
// 后端只保证当前页按 contest_id 聚合；同一个竞赛可能跨页再次出现。
let seenContestIds = new Set<string>()

const normalizedQuery = computed(() => filters.query.trim())
const isSearchMode = computed(() => appliedFilters.query.length >= 2)
const shortQueryHint = computed(() =>
  normalizedQuery.value.length === 1 ? '至少输入 2 个字符' : '',
)
/**
 * 搜索条件只要处于“正在输入”或“已经应用”状态，就认为用户正在主动发现比赛。
 * 此时推荐区收起，避免个性化内容干扰明确的搜索意图。
 */
const hasActiveFilters = computed(
  () =>
    Boolean(
      filters.query.trim()
      || filters.level
      || filters.category
      || appliedFilters.query
      || appliedFilters.level
      || appliedFilters.category,
    ),
)
/**
 * 渲染前再做一次保护性过滤和数量限制。
 *
 * 后端已经执行相同规则，但前端仍只展示当前开放报名且通过初步筛选的结果。
 * 符合条件的比赛不足 3 条时按实际数量展示，不使用未通过筛选的候选补位。
 */
const visibleRecommendations = computed(() =>
  recommendations.value
    .filter((item) => item.registration_open && item.preliminarily_eligible)
    .slice(0, 3),
)
/**
 * 推荐区仅对学生、非搜索状态且存在有效偏好时出现。
 *
 * 学生刚浏览后，Flink 窗口可能尚未完成；此时 preferredCategory 仍为 null，
 * 页面按无偏好处理并隐藏推荐区，不使用报名提醒或默认分类伪造推荐。
 */
const showRecommendationSection = computed(
  () =>
    !isSearchMode.value
    && auth.hasRole('STUDENT')
    && !hasActiveFilters.value
    && preferredCategory.value !== null
    && visibleRecommendations.value.length > 0,
)
const browseInitialLoading = computed(() => browseLoading.value && !browseLoaded.value)
const searchInitialLoading = computed(() => searchLoading.value && !searchLoaded.value)
const panelBusy = computed(
  () => browseLoading.value || searchLoading.value || loadMoreLoading.value,
)
const canLoadMore = computed(
  // null 是唯一的“没有更多”信号。非 null 时按钮可加载下一页。
  () =>
    nextSearchAfter.value !== null
    && !searchLoading.value
    && !loadMoreLoading.value,
)

function routeValue(value: unknown): string {
  if (Array.isArray(value)) return String(value[0] ?? '')
  return typeof value === 'string' ? value : ''
}

function isContestLevel(value: string): value is ContestLevel {
  return value === 'SCHOOL' || value === 'PROVINCE' || value === 'NATIONAL'
}

/**
 * 取消所有待执行/执行中的联想：
 * - 清定时器，阻止尚未触发的防抖任务；
 * - abort 正在进行的 XHR；
 * - sequence 自增，使已经拿到响应的旧 Promise 也失效。
 */
function cancelSuggestions(): void {
  suggestionSequence += 1
  if (suggestionTimer) {
    clearTimeout(suggestionTimer)
    suggestionTimer = null
  }
  suggestionController?.abort()
  suggestionController = null
  suggestions.value = []
  suggestionLoading.value = false
  suggestionError.value = ''
}

async function fetchSuggestions(query: string, sequence: number): Promise<void> {
  const controller = new AbortController()
  suggestionController = controller
  suggestionLoading.value = true
  suggestionError.value = ''
  try {
    const data = await listSearchSuggestions(
      { q: query, limit: 8 },
      controller.signal,
    )
    // 即使浏览器没有及时取消旧 XHR，只要序号或当前输入已变化，也不能写状态。
    if (
      sequence !== suggestionSequence
      || controller.signal.aborted
      || normalizedQuery.value !== query
    ) {
      return
    }
    suggestions.value = data.items
  } catch (error) {
    if (sequence !== suggestionSequence || controller.signal.aborted) return
    suggestionError.value = getSearchErrorMessage(error, '联想加载失败')
  } finally {
    if (sequence === suggestionSequence) {
      suggestionLoading.value = false
    }
  }
}

function scheduleSuggestions(value: string): void {
  filters.query = value
  cancelSuggestions()
  const query = value.trim()
  if (query.length < 2) return

  // 300ms 内的连续输入只保留最后一次，减少联想请求数量。
  const sequence = suggestionSequence
  suggestionTimer = setTimeout(() => {
    suggestionTimer = null
    void fetchSuggestions(query, sequence)
  }, 300)
}

function retrySuggestions(): void {
  const query = normalizedQuery.value
  if (query.length < 2) return
  cancelSuggestions()
  void fetchSuggestions(query, suggestionSequence)
}

function handleSuggestionSelect(item: SearchSuggestion): void {
  // 契约要求选中联想后回填并执行正式搜索，不直接跳详情。
  filters.query = item.text
  cancelSuggestions()
  void applyFilters()
}

async function syncUrl(): Promise<void> {
  // 使用 appliedFilters 而不是未提交的 filters，保证刷新能恢复上一轮有效搜索。
  const query = { ...route.query }
  if (appliedFilters.query) query.q = appliedFilters.query
  else delete query.q
  if (appliedFilters.level) query.level = appliedFilters.level
  else delete query.level
  if (appliedFilters.query && appliedFilters.category) {
    query.category = appliedFilters.category
  } else {
    delete query.category
  }
  await router.replace({ path: route.path, query, hash: route.hash })
}

function resetSearchState(): void {
  // 新搜索开始时清空游标和跨页集合，旧分页状态不能带到新关键词。
  searchSequence += 1
  searchController?.abort()
  searchController = null
  searchLoading.value = false
  searchLoaded.value = false
  searchError.value = ''
  results.value = []
  nextSearchAfter.value = null
  loadMoreLoading.value = false
  loadMoreError.value = ''
  seenContestIds = new Set<string>()
}

async function executeSearch(reset: boolean): Promise<void> {
  if (reset) {
    // reset=true：关键词/筛选发生实质变化，从第一页重新开始。
    if (searchLoading.value) return
    searchSequence += 1
    searchController?.abort()
    const controller = new AbortController()
    searchController = controller
    const sequence = searchSequence
    searchLoading.value = true
    searchLoaded.value = false
    searchError.value = ''
    loadMoreError.value = ''
    try {
      const data = await searchContests(
        {
          q: appliedFilters.query,
          level: appliedFilters.level || undefined,
          category: appliedFilters.category || undefined,
          size: 20,
        },
        controller.signal,
      )
      if (sequence !== searchSequence || controller.signal.aborted) return
      // 当前页先做一次去重，处理同一 contest_id 的多条 ES 命中。
      seenContestIds = new Set<string>()
      results.value = data.items.filter((item) => {
        if (seenContestIds.has(item.contest_id)) return false
        seenContestIds.add(item.contest_id)
        return true
      })
      nextSearchAfter.value = data.next_search_after
    } catch (error) {
      if (sequence !== searchSequence || controller.signal.aborted) return
      searchError.value = getSearchErrorMessage(error, '全文检索失败')
    } finally {
      if (sequence === searchSequence) {
        searchLoading.value = false
        searchLoaded.value = true
      }
    }
    return
  }

  // reset=false：只沿 next_search_after 向后追加，不重新请求第一页。
  if (!canLoadMore.value || nextSearchAfter.value === null) return
  const sequence = searchSequence
  const controller = new AbortController()
  searchController = controller
  loadMoreLoading.value = true
  loadMoreError.value = ''
  try {
    let cursor: NextSearchAfter = nextSearchAfter.value
    // 防止服务端异常返回相同游标导致无限循环。
    const visitedCursors = new Set<string>()

    while (cursor !== null) {
      const cursorKey = JSON.stringify(cursor)
      if (visitedCursors.has(cursorKey)) break
      visitedCursors.add(cursorKey)

      const data = await searchContests(
        {
          q: appliedFilters.query,
          level: appliedFilters.level || undefined,
          category: appliedFilters.category || undefined,
          size: 20,
          search_after: cursor,
        },
        controller.signal,
      )
      if (sequence !== searchSequence || controller.signal.aborted) return

      const unseen = data.items.filter((item) => {
        if (seenContestIds.has(item.contest_id)) return false
        seenContestIds.add(item.contest_id)
        return true
      })
      if (unseen.length > 0) {
        results.value = [...results.value, ...unseen]
      }
      nextSearchAfter.value = data.next_search_after
      cursor = data.next_search_after

      // 后端当前页按 contest_id 聚合后，后续页可能只含已展示过的竞赛。
      // 只有游标为 null 才是末页，因此无新增时必须继续向后加载。
      // 当前页可能全是前面已经展示过的竞赛；此时继续取下一页。
      // 只有 unseen 非空才结束本次“加载更多”操作。
      if (unseen.length > 0) break
    }
  } catch (error) {
    if (sequence !== searchSequence || controller.signal.aborted) return
    loadMoreError.value = getSearchErrorMessage(error, '加载更多失败')
  } finally {
    if (sequence === searchSequence) {
      loadMoreLoading.value = false
    }
  }
}

async function loadContests(): Promise<void> {
  // 没有有效关键词时走原有普通浏览接口，保留推荐区和传统页码分页。
  if (browseLoading.value) return
  browseLoading.value = true
  browseError.value = ''
  try {
    const query: ContestListQuery = {
      page: page.value,
      size: size.value,
      sort: '-created_at',
    }
    if (appliedFilters.level) query.level = appliedFilters.level
    const data = await listContests(query)
    contests.value = data.items
    total.value = data.total
  } catch (error) {
    browseError.value = getContestErrorMessage(error, '竞赛列表加载失败')
  } finally {
    browseLoading.value = false
    browseLoaded.value = true
  }
}

async function loadRecommendations(): Promise<void> {
  if (!auth.hasRole('STUDENT')) return
  recommendationLoading.value = true
  try {
    const data = await listRecommendations()
    /*
     * view_count 是最近 7 天内已经完成的 Flink 5 分钟窗口次数总和，不是当前
     * 页面点击一次的即时计数器。推荐接口失败时只清空推荐状态，不阻断普通列表。
     */
    preferredCategory.value = data.preferred_category
    recommendations.value = data.recommendations
  } catch {
    preferredCategory.value = null
    recommendations.value = []
  } finally {
    recommendationLoading.value = false
  }
}

async function loadCategories(): Promise<void> {
  try {
    categories.value = await listContestCategories()
  } catch {
    categories.value = []
  }
}

async function applyFilters(): Promise<void> {
  const query = normalizedQuery.value
  if (query.length === 1) {
    // 单字符只提示，不发联想或正式搜索请求。
    cancelSuggestions()
    return
  }

  cancelSuggestions()
  page.value = 1
  browseError.value = ''
  resetSearchState()

  appliedFilters.query = query.length >= 2 ? query : ''
  appliedFilters.level = filters.level
  appliedFilters.category = query.length >= 2 ? filters.category : ''
  if (!appliedFilters.query) {
    filters.category = ''
  }
  await syncUrl()

  if (appliedFilters.query) {
    await executeSearch(true)
  } else {
    await loadContests()
  }
}

async function resetFilters(): Promise<void> {
  cancelSuggestions()
  filters.query = ''
  filters.level = ''
  filters.category = ''
  appliedFilters.query = ''
  appliedFilters.level = ''
  appliedFilters.category = ''
  page.value = 1
  resetSearchState()
  await syncUrl()
  await loadContests()
}

function retrySearch(): void {
  if (results.value.length > 0) {
    void executeSearch(false)
  } else {
    void executeSearch(true)
  }
}

/**
 * 打开竞赛系列的届次抽屉。
 *
 * 该操作只加载竞赛和届次列表，不发送浏览埋点；学生真正进入具体届次详情后，
 * 才由 EditionDetailPage 上报 contest_detail_viewed。
 */
const openEditions = async (contestItem: ContestItem): Promise<void> => {
  drawerVisible.value = true
  drawerLoading.value = true
  selectedContest.value = null
  selectedEditions.value = []
  try {
    const [detail, editions] = await Promise.all([
      getContest(contestItem.id),
      listContestEditions(contestItem.id, { page: 1, size: 100, sort: '-year' }),
    ])
    selectedContest.value = detail
    selectedEditions.value = editions.items
  } catch (error) {
    ElMessage.error(getContestErrorMessage(error, '届次列表加载失败'))
    drawerVisible.value = false
  } finally {
    drawerLoading.value = false
  }
}

/** 普通列表、搜索结果和推荐卡片最终都进入同一个届次详情路由。 */
function openEdition(editionId: string): void {
  void router.push(`/contests/${editionId}`)
}

/** 推荐必须跳转到具体届次，不能只跳竞赛系列主页。 */
function openRecommendedEdition(recommendation: RecommendedEdition): void {
  openEdition(recommendation.edition_id)
}

function hydrateFromUrl(): void {
  // 刷新页面时从 URL 恢复关键词、级别和分类，并直接重放正式搜索。
  const q = routeValue(route.query.q).trim()
  const levelValue = routeValue(route.query.level)
  const categoryValue = routeValue(route.query.category)
  filters.query = q
  filters.level = isContestLevel(levelValue) ? levelValue : ''
  filters.category = q.length >= 2 ? categoryValue : ''
  appliedFilters.query = q.length >= 2 ? q : ''
  appliedFilters.level = filters.level
  appliedFilters.category = filters.category
  if (appliedFilters.query) {
    void executeSearch(true)
  } else {
    void loadContests()
  }
}

/**
 * 初始化分类筛选、推荐区和普通/搜索列表。
 *
 * 三个请求互不阻塞：推荐链路不可用时，学生仍能正常浏览和搜索竞赛。
 */
onMounted(() => {
  void loadCategories()
  void loadRecommendations()
  hydrateFromUrl()
})

onBeforeUnmount(() => {
  // 页面离开后组件已经不存在，必须阻止定时器和在途请求继续写响应式状态。
  cancelSuggestions()
  searchSequence += 1
  searchController?.abort()
})
</script>

<template>
  <main class="contest-list-page">
    <PageHeader
      class="contest-page-header"
      eyebrow="Competition catalog"
      title="竞赛中心"
      subtitle="浏览已发布赛事；输入至少 2 个字符可使用全文检索与联想。"
      :show-back="true"
      :back-label="returnLabel"
      @back="handleReturn"
    />

    <FilterPanel
      title="搜索与筛选"
      description="关键词、级别和分类会写入 URL；无关键词时保留原有竞赛浏览和传统分页。"
      aria-label="竞赛搜索和筛选"
      :loading="panelBusy"
      :disabled="panelBusy"
    >
      <template #actions>
        <el-button type="primary" :disabled="panelBusy" @click="applyFilters">
          查询
        </el-button>
        <el-button :disabled="panelBusy" @click="resetFilters">重置</el-button>
      </template>
      <el-form class="contest-filter-form" :inline="true" @submit.prevent="applyFilters">
        <el-form-item label="全文检索" class="search-field">
          <SearchSuggestInput
            :model-value="filters.query"
            :suggestions="suggestions"
            :loading="suggestionLoading"
            :error="suggestionError"
            :hint="shortQueryHint"
            :disabled="panelBusy"
            @update:model-value="filters.query = $event"
            @input="scheduleSuggestions"
            @search="applyFilters"
            @select="handleSuggestionSelect"
            @retry="retrySuggestions"
          />
        </el-form-item>
        <el-form-item label="级别">
          <el-select v-model="filters.level" clearable placeholder="全部级别">
            <el-option
              v-for="option in CONTEST_LEVEL_OPTIONS"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="分类">
          <el-select
            v-model="filters.category"
            clearable
            filterable
            placeholder="全部分类"
            :disabled="normalizedQuery.length < 2 || panelBusy"
          >
            <el-option
              v-for="item in categories"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
      </el-form>
    </FilterPanel>

    <section
      v-if="showRecommendationSection"
      v-loading="recommendationLoading"
      class="recommendation-section"
    >
      <div class="recommendation-heading">
        <div>
          <p class="eyebrow">Based on your recent interests</p>
          <h2>为你推荐</h2>
          <p>
            你最近关注
            <strong>{{ preferredCategory?.category_name }}</strong>
            <span> · {{ preferredCategory?.view_count }} 次浏览</span>
          </p>
        </div>
        <el-tag effect="plain" type="success">
          {{ preferredCategory?.reason }}
        </el-tag>
      </div>
      <div class="recommendation-grid">
        <button
          v-for="item in visibleRecommendations"
          :key="item.edition_id"
          type="button"
          class="recommendation-card"
          @click="openRecommendedEdition(item)"
        >
          <span class="recommendation-topline">
            <el-tag effect="plain">{{ CONTEST_LEVEL_LABELS[item.level] }}</el-tag>
            <span class="registration-state">当前开放报名</span>
          </span>
          <strong>{{ item.contest_name }}</strong>
          <span class="recommendation-edition">{{ item.edition_name }}</span>
          <span class="recommendation-category">{{ item.category_name }}</span>
          <span class="recommendation-reason">{{ item.reason }}</span>
          <span class="recommendation-deadline">
            报名截止 · {{ formatContestDateTime(item.register_deadline) }}
          </span>
        </button>
      </div>
      <p class="recommendation-note">
        推荐仅表示当前开放报名，不承诺最终报名资格。
      </p>
    </section>

    <section v-if="isSearchMode" class="search-results" aria-live="polite">
      <header class="result-summary">
        <div>
          <p class="eyebrow">Full-text search</p>
          <h2>“{{ appliedFilters.query }}”的搜索结果</h2>
          <p v-if="searchLoaded && !searchError">
            当前已显示 {{ results.length }} 个竞赛
          </p>
        </div>
      </header>

      <PageState
        v-if="searchInitialLoading"
        state="loading"
        title="正在执行全文检索"
      />
      <PageState
        v-else-if="searchError && results.length === 0"
        state="error"
        title="全文检索失败"
        :description="searchError"
        @retry="retrySearch"
      />
      <PageState
        v-else-if="searchLoaded && results.length === 0"
        state="empty"
        title="没有匹配结果"
        description="可以更换关键词，或清空搜索条件返回竞赛浏览。"
      >
        <template #actions>
          <el-button :disabled="panelBusy" @click="resetFilters">清空搜索</el-button>
        </template>
      </PageState>
      <template v-else>
        <div v-loading="searchLoading" class="search-result-list">
          <SearchResultCard
            v-for="item in results"
            :key="item.contest_id"
            :item="item"
            @open-edition="openEdition"
          />
        </div>
        <el-alert
          v-if="loadMoreError"
          :title="loadMoreError"
          type="error"
          show-icon
          :closable="false"
        >
          <template #default>
            <el-button link type="primary" @click="retrySearch">重试</el-button>
          </template>
        </el-alert>
        <div class="load-more-row">
          <el-button
            type="primary"
            plain
            :loading="loadMoreLoading"
            :disabled="!canLoadMore"
            @click="executeSearch(false)"
          >
            {{ nextSearchAfter === null ? '没有更多结果' : '加载更多' }}
          </el-button>
        </div>
      </template>
    </section>

    <section v-else class="browse-results">
      <PageState
        v-if="browseInitialLoading"
        state="loading"
        title="正在加载竞赛列表"
      />
      <PageState
        v-else-if="browseError"
        state="error"
        title="竞赛列表加载失败"
        :description="browseError"
        @retry="loadContests"
      />
      <PageState
        v-else-if="browseLoaded && contests.length === 0"
        state="empty"
        title="暂无已发布竞赛"
        description="当前筛选条件下没有可展示的竞赛。"
      >
        <template #actions>
          <el-button :disabled="browseLoading" @click="resetFilters">清空筛选</el-button>
        </template>
      </PageState>
      <template v-else>
        <div v-loading="browseLoading" class="contest-grid">
          <article
            v-for="contestItem in contests"
            :key="contestItem.id"
            class="contest-card"
          >
            <div class="card-topline">
              <span class="card-tags">
                <el-tag effect="plain">
                  {{ CONTEST_LEVEL_LABELS[contestItem.level] }}
                </el-tag>
                <el-tag effect="plain" type="success">
                  {{ contestItem.category_name || '未分类' }}
                </el-tag>
              </span>
              <span>{{ contestItem.organizer || '主办方待补充' }}</span>
            </div>
            <h2>{{ contestItem.contest_name }}</h2>
            <p class="series-code notranslate" translate="no">
              {{ contestItem.series_code }}
            </p>
            <p class="contest-note">
              竞赛主档可包含多个历史或当前届次，进入后查看每一届独立赛程。
            </p>
            <el-button type="primary" plain @click="openEditions(contestItem)">
              查看届次
            </el-button>
          </article>
        </div>
        <div class="pagination-row">
          <el-pagination
            v-model:current-page="page"
            v-model:page-size="size"
            :total="total"
            :page-sizes="[9, 18, 36]"
            :disabled="browseLoading"
            layout="total, sizes, prev, pager, next"
            background
            @current-change="loadContests"
            @size-change="loadContests"
          />
        </div>
      </template>
    </section>

    <el-drawer
      v-model="drawerVisible"
      :title="selectedContest?.contest_name || '竞赛届次'"
      size="min(500px, 94vw)"
    >
      <div v-loading="drawerLoading" class="edition-drawer">
        <p v-if="selectedContest?.intro" class="contest-intro">
          {{ selectedContest.intro }}
        </p>
        <div class="edition-list">
          <button
            v-for="edition in selectedEditions"
            :key="edition.id"
            type="button"
            class="edition-row"
            @click="openEdition(edition.id)"
          >
            <span>
              <strong>{{ edition.edition_name }}</strong>
              <small>
                {{ edition.year }} 年 · {{ edition.owner_org_name || '主办组织' }}
                · {{ EDITION_VISIBILITY_LABELS[edition.visibility] }}
              </small>
            </span>
            <el-tag :type="edition.status === 'DRAFT' ? 'info' : 'success'">
              {{ EDITION_STATUS_LABELS[edition.status] }}
            </el-tag>
          </button>
          <el-empty
            v-if="!drawerLoading && selectedEditions.length === 0"
            description="暂无可见届次"
          />
        </div>
      </div>
    </el-drawer>
  </main>
</template>

<style scoped>
.contest-list-page {
  display: grid;
  gap: var(--space-4);
  min-height: 100vh;
  padding: var(--space-6) clamp(var(--space-4), 4vw, var(--space-8));
  color: var(--color-text-primary);
  background: var(--color-bg-page);
}

.contest-page-header,
.filter-panel,
.recommendation-section,
.search-results,
.browse-results,
.edition-drawer {
  width: 100%;
  max-width: 1180px;
  margin: 0 auto;
}

.contest-filter-form {
  display: flex;
  width: 100%;
  min-width: 0;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: var(--space-2);
  margin: 0;
}

.search-field {
  flex: 1 1 420px;
  min-width: min(100%, 320px);
}

.contest-filter-form :deep(.el-form-item) {
  margin-right: 0;
  margin-bottom: 0;
}

.contest-filter-form :deep(.el-select) {
  width: 160px;
}

.recommendation-section {
  padding: var(--space-6);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: var(--shadow-sm);
}

.recommendation-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  margin-bottom: var(--space-4);
}

.recommendation-heading h2,
.result-summary h2,
.contest-card h2 {
  margin: var(--space-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

.recommendation-heading p:not(.eyebrow),
.recommendation-note,
.result-summary p,
.contest-note,
.card-topline,
.series-code {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.eyebrow {
  margin: 0;
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  letter-spacing: 0.14em;
  text-transform: uppercase;
}

.recommendation-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--space-3);
}

.recommendation-card {
  display: flex;
  min-height: 188px;
  padding: var(--space-4);
  flex-direction: column;
  align-items: flex-start;
  gap: var(--space-2);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  color: var(--color-text-primary);
  background: var(--color-bg-subtle);
  cursor: pointer;
  text-align: left;
}

.recommendation-card:hover {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
}

.recommendation-topline {
  display: flex;
  width: 100%;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}

.registration-state {
  color: var(--color-success-text);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.recommendation-card strong {
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-semibold);
  line-height: var(--line-height-normal);
}

.recommendation-edition,
.recommendation-reason,
.recommendation-deadline,
.recommendation-note {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.recommendation-category {
  color: var(--color-warning-text);
  font-size: var(--font-size-xs);
}

.recommendation-deadline {
  margin-top: auto;
}

.recommendation-note {
  margin: var(--space-3) 0 0;
}

.search-results,
.browse-results {
  display: grid;
  gap: var(--space-4);
}

.result-summary {
  display: flex;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4) 0 0;
}

.result-summary p {
  margin: var(--space-1) 0 0;
}

.search-result-list {
  display: grid;
  gap: var(--space-3);
  min-height: 160px;
}

.load-more-row {
  display: flex;
  justify-content: center;
  padding-top: var(--space-2);
}

.load-more-row :deep(.el-button) {
  min-width: 160px;
  min-height: 44px;
}

.contest-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--space-4);
  min-height: 220px;
}

.contest-card {
  display: flex;
  min-height: 230px;
  padding: var(--space-6);
  flex-direction: column;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: var(--shadow-sm);
}

.card-topline {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  font-size: var(--font-size-xs);
}

.card-tags {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.contest-card h2 {
  margin-top: var(--space-6);
}

.series-code {
  margin: 0 0 var(--space-2);
  font-family: Consolas, monospace;
  font-size: var(--font-size-xs);
  letter-spacing: 0.08em;
}

.contest-note {
  margin: 0 0 var(--space-6);
  line-height: var(--line-height-relaxed);
}

.contest-card :deep(.el-button) {
  align-self: flex-start;
  min-height: 44px;
  margin-top: auto;
}

.pagination-row {
  display: flex;
  justify-content: flex-end;
  overflow-x: auto;
}

.pagination-row :deep(.btn-prev),
.pagination-row :deep(.btn-next),
.pagination-row :deep(.el-pager li) {
  min-width: 44px;
  height: 44px;
  line-height: 44px;
}

.edition-drawer {
  min-height: 200px;
}

.contest-intro {
  margin: 0 0 var(--space-4);
  padding: var(--space-3);
  border-radius: var(--radius-md);
  color: var(--color-text-secondary);
  background: var(--color-bg-subtle);
  line-height: var(--line-height-relaxed);
}

.edition-list {
  display: grid;
  gap: var(--space-3);
}

.edition-row {
  display: flex;
  min-height: 44px;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  color: var(--color-text-primary);
  background: var(--color-bg-surface);
  cursor: pointer;
  text-align: left;
}

.edition-row:hover {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
}

.edition-row span {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: var(--space-1);
}

.edition-row small {
  color: var(--color-text-secondary);
}

@media (max-width: 1023px) {
  .contest-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 767px) {
  .recommendation-grid,
  .contest-grid {
    grid-template-columns: 1fr;
  }

  .recommendation-heading,
  .result-summary {
    flex-direction: column;
  }

  .contest-filter-form,
  .search-field {
    width: 100%;
  }

  .contest-filter-form :deep(.el-form-item),
  .contest-filter-form :deep(.el-select) {
    width: 100%;
  }
}

@media (max-width: 640px) {
  .contest-list-page {
    padding: var(--space-4) var(--space-3);
  }

  .recommendation-section,
  .contest-card {
    padding: var(--space-4);
  }

  .card-topline,
  .edition-row {
    align-items: flex-start;
    flex-direction: column;
  }

  .pagination-row {
    justify-content: flex-start;
  }
}
</style>
