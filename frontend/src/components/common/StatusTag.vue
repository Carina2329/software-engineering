<script setup lang="ts">
type Tone = 'primary' | 'success' | 'warning' | 'danger' | 'info'
type TagEffect = 'light' | 'plain' | 'dark'

withDefaults(defineProps<{
  label: string
  tone?: Tone
  effect?: TagEffect
}>(), {
  tone: 'info',
  effect: 'light',
})
</script>

<template>
  <el-tag :type="tone" :effect="effect" class="status-tag">
    <slot>{{ label }}</slot>
  </el-tag>
</template>

<style scoped>
.status-tag { min-height: 24px; padding: 0 var(--space-2); border-radius: var(--radius-pill); font-size: var(--font-size-xs); line-height: 24px; }
</style>
