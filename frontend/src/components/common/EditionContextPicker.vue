<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  getContestErrorMessage,
  listContestEditions,
  listContests,
} from '../../api/contest'
import { EDITION_STATUS_LABELS } from '../../types/contest'
import type { EditionItem } from '../../types/contest'
import PageState from './PageState.vue'

interface EditionChoice extends EditionItem {
  contest_name: string
}

withDefaults(defineProps<{
  title?: string
  description?: string
}>(), {
  title: '选择竞赛届次',
  description: '队伍和报名状态属于具体届次，请选择后再继续。',
})

const emit = defineEmits<{
  select: [editionId: string]
}>()

const router = useRouter()
const loading = ref(false)
const error = ref('')
const choices = ref<EditionChoice[]>([])
const selectedId = ref('')
const selectedChoice = computed(
  () => choices.value.find((choice) => choice.id === selectedId.value) ?? null,
)

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const contests = await listContests({ page: 1, size: 100 })
    const editionPages = await Promise.all(
      contests.items.map(async (contest) => {
        const page = await listContestEditions(contest.id, {
          page: 1,
          size: 100,
        })
        return page.items.map((edition) => ({
          ...edition,
          contest_name: contest.contest_name,
        }))
      }),
    )
    choices.value = editionPages
      .flat()
      .sort((left, right) => (
        right.year - left.year
        || left.contest_name.localeCompare(right.contest_name, 'zh-CN')
        || left.edition_name.localeCompare(right.edition_name, 'zh-CN')
      ))
    selectedId.value = choices.value[0]?.id ?? ''
  } catch (loadError) {
    error.value = getContestErrorMessage(loadError, '竞赛届次加载失败')
  } finally {
    loading.value = false
  }
}

function enterSelectedEdition(): void {
  if (selectedId.value) {
    emit('select', selectedId.value)
  }
}

onMounted(load)
</script>

<template>
  <PageState
    v-if="loading"
    state="loading"
    loading-text="正在加载可查看的竞赛届次"
  />
  <PageState
    v-else-if="error"
    state="error"
    title="竞赛届次加载失败"
    :description="error"
    @retry="load"
  />
  <PageState
    v-else-if="choices.length === 0"
    state="empty"
    title="暂无可查看的竞赛届次"
    description="当前没有已发布且对你可见的届次，可以先去竞赛中心查看。"
  >
    <template #actions>
      <el-button type="primary" @click="router.push('/contests')">前往竞赛中心</el-button>
    </template>
  </PageState>
  <PageState
    v-else
    state="empty"
    :title="title"
    :description="description"
  >
    <template #actions>
      <div class="picker-actions">
        <div class="edition-picker">
          <el-select
            v-model="selectedId"
            filterable
            placeholder="选择竞赛届次"
            aria-label="选择竞赛届次"
          >
            <el-option
              v-for="choice in choices"
              :key="choice.id"
              :value="choice.id"
              :label="`${choice.year} · ${choice.edition_name}（${EDITION_STATUS_LABELS[choice.status]}）`"
            />
          </el-select>
          <el-button type="primary" @click="enterSelectedEdition">继续</el-button>
        </div>
        <p v-if="selectedChoice" class="selected-context">
          {{ selectedChoice.contest_name }} · {{ EDITION_STATUS_LABELS[selectedChoice.status] }}
        </p>
      </div>
    </template>
  </PageState>
</template>

<style scoped>
.edition-picker {
  display: grid;
  grid-template-columns: minmax(240px, 420px) auto;
  gap: var(--space-2);
  width: min(100%, 540px);
}

.picker-actions {
  display: grid;
  justify-items: center;
  width: 100%;
}

.edition-picker :deep(.el-button) {
  margin-left: 0;
}

.selected-context {
  width: min(100%, 540px);
  margin: var(--space-3) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  overflow-wrap: anywhere;
}

@media (max-width: 640px) {
  .edition-picker {
    grid-template-columns: 1fr;
    width: 100%;
  }

  .edition-picker :deep(.el-button) {
    width: 100%;
  }
}
</style>
