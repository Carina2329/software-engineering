<script setup lang="ts">
import AdminWorkspaceHeader from '../common/AdminWorkspaceHeader.vue'
import StatusTag from '../common/StatusTag.vue'

type Tone = 'primary' | 'success' | 'warning' | 'danger' | 'info'
type Variant = 'default' | 'brand'

withDefaults(defineProps<{
  variant?: Variant
  contestName?: string
  editionName?: string
  year?: number | null
  statusLabel?: string
  statusTone?: Tone
  readOnly?: boolean
  backLabel?: string
}>(), {
  variant: 'default',
  contestName: '当前竞赛',
  editionName: '当前届次',
  year: null,
  statusLabel: '',
  statusTone: 'info',
  readOnly: false,
  backLabel: '返回届次列表',
})

const emit = defineEmits<{
  back: []
}>()
</script>

<template>
  <AdminWorkspaceHeader
    :tone="variant === 'brand' ? 'brand' : 'plain'"
    :context="contestName"
    :title="editionName"
  >
    <template #meta>
      <span v-if="year">{{ year }} 年</span>
      <StatusTag v-if="statusLabel" :label="statusLabel" :tone="statusTone" />
      <StatusTag v-if="readOnly" label="只读" tone="danger" />
      <slot name="meta" />
    </template>
    <template #actions>
      <slot />
      <el-button plain @click="emit('back')">
        {{ backLabel }}
      </el-button>
    </template>
  </AdminWorkspaceHeader>
</template>

<style scoped>
</style>
