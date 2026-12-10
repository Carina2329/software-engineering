<script setup lang="ts">
import { computed } from 'vue'

export type PageStateKind = 'loading' | 'empty' | 'error' | 'forbidden'

const props = withDefaults(defineProps<{
  state: PageStateKind
  title?: string
  description?: string
  retryText?: string
  loadingText?: string
}>(), {
  title: '',
  description: '',
  retryText: '重试',
  loadingText: '正在加载',
})

const emit = defineEmits<{
  retry: []
}>()

const resolvedTitle = computed(() => {
  if (props.title) return props.title
  return {
    loading: props.loadingText,
    empty: '暂无数据',
    error: '加载失败',
    forbidden: '无权访问',
  }[props.state]
})

const resolvedDescription = computed(() => {
  if (props.description) return props.description
  return {
    loading: '请稍候，数据加载完成后自动显示。',
    empty: '当前条件下没有可展示的数据。',
    error: '数据暂时无法加载，请稍后重试。',
    forbidden: '当前账号没有访问该资源的权限。',
  }[props.state]
})
</script>

<template>
  <section
    class="page-state"
    :class="'is-' + state"
    :role="state === 'error' || state === 'forbidden' ? 'alert' : 'status'"
    :aria-busy="state === 'loading'"
    :aria-label="resolvedTitle"
  >
    <slot v-if="$slots.default" />
    <template v-else-if="state === 'loading'">
      <el-skeleton :rows="3" animated />
      <p>{{ resolvedTitle }}</p>
    </template>
    <el-empty v-else-if="state === 'empty'" :description="resolvedTitle">
      <p class="page-state__description">{{ resolvedDescription }}</p>
      <slot name="actions" />
    </el-empty>
    <el-result v-else :icon="state === 'forbidden' ? 'warning' : 'error'" :title="resolvedTitle" :sub-title="resolvedDescription">
      <template #extra>
        <slot name="actions">
          <el-button v-if="state === 'error'" type="primary" @click="emit('retry')">{{ retryText }}</el-button>
        </slot>
      </template>
    </el-result>
  </section>
</template>

<style scoped>
.page-state { display: grid; min-height: 220px; place-items: center; padding: var(--space-8); color: var(--color-text-secondary); text-align: center; }
.page-state.is-loading { align-content: center; justify-items: stretch; max-width: 720px; margin: 0 auto; }
.page-state.is-loading p { margin: var(--space-4) 0 0; color: var(--color-text-muted); font-size: var(--font-size-sm); }
.page-state :deep(.el-empty__description p), .page-state__description { color: var(--color-text-secondary); font-size: var(--font-size-sm); line-height: var(--line-height-relaxed); }
.page-state :deep(.el-result__title p) { color: var(--color-text-primary); font-size: var(--font-size-lg); }
.page-state :deep(.el-result__subtitle p) { color: var(--color-text-secondary); font-size: var(--font-size-sm); }
.page-state :deep(.el-button) { min-height: 44px; }
@media (max-width: 640px) { .page-state { min-height: 180px; padding: var(--space-6) var(--space-4); } }
</style>
