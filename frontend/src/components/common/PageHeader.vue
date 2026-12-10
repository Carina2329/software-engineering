<script setup lang="ts">
type HeadingLevel = 1 | 2 | 3

withDefaults(defineProps<{
  title: string
  subtitle?: string
  eyebrow?: string
  backLabel?: string
  headingLevel?: HeadingLevel
  showBack?: boolean
  sticky?: boolean
}>(), {
  subtitle: '',
  eyebrow: '',
  backLabel: '返回',
  headingLevel: 1,
  showBack: false,
  sticky: false,
})

const emit = defineEmits<{
  back: []
}>()
</script>

<template>
  <header class="page-header" :class="{ 'is-sticky': sticky }">
    <div class="page-header__main">
      <el-button v-if="showBack" class="page-header__back" link type="primary" @click="emit('back')">
        ← {{ backLabel }}
      </el-button>
      <p v-if="eyebrow" class="page-header__eyebrow">{{ eyebrow }}</p>
      <component :is="'h' + headingLevel" class="page-header__title">{{ title }}</component>
      <p v-if="subtitle" class="page-header__subtitle">{{ subtitle }}</p>
      <slot />
    </div>
    <div v-if="$slots.actions" class="page-header__actions">
      <slot name="actions" />
    </div>
  </header>
</template>

<style scoped>
.page-header { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-6); padding-bottom: var(--space-6); border-bottom: 1px solid var(--color-border); }
.page-header.is-sticky { position: sticky; top: var(--workspace-header-offset, 0px); z-index: var(--z-sticky); padding-top: var(--space-3); background: var(--color-bg-page); }
.page-header__main { min-width: 0; }
.page-header__back { min-height: 44px; height: 44px; margin-bottom: var(--space-2); padding: 0 var(--space-1); }
.page-header__eyebrow { margin: 0 0 var(--space-2); color: var(--color-primary); font-size: var(--font-size-xs); font-weight: var(--font-weight-semibold); letter-spacing: .14em; text-transform: uppercase; }
.page-header__title { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-xl); font-weight: var(--font-weight-semibold); line-height: var(--line-height-tight); }
.page-header__subtitle { max-width: 72ch; margin: var(--space-2) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-sm); line-height: var(--line-height-relaxed); }
.page-header__actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: var(--space-2); min-height: 44px; }
.page-header__actions :deep(.el-button) { min-height: 44px; }
@media (max-width: 640px) { .page-header { flex-direction: column; gap: var(--space-4); } .page-header__actions { width: 100%; justify-content: flex-start; } .page-header__actions :deep(.el-button) { flex: 1 1 auto; } }
</style>
