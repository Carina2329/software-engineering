<script setup lang="ts">
import AdminWorkspaceHeader from '../common/AdminWorkspaceHeader.vue'
import StatusTag from '../common/StatusTag.vue'

type Tone = 'primary' | 'success' | 'warning' | 'danger' | 'info'

withDefaults(defineProps<{
  contestName?: string
  editionName?: string
  year?: number | null
  statusLabel?: string
  statusTone?: Tone
}>(), {
  contestName: '作品与评审',
  editionName: '评审工作区',
  year: null,
  statusLabel: '',
  statusTone: 'info',
})

const emit = defineEmits<{ switchEdition: [] }>()
</script>

<template>
  <AdminWorkspaceHeader
    :context="contestName"
    :title="editionName"
  >
    <template #meta>
      <span v-if="year" class="review-workspace-header__year">{{ year }} 年</span>
      <StatusTag v-if="statusLabel" :label="statusLabel" :tone="statusTone" />
    </template>
    <template #actions>
      <el-button plain @click="emit('switchEdition')">
        切换届次
      </el-button>
    </template>
  </AdminWorkspaceHeader>
</template>

<style scoped>
@media (max-width: 760px) {
  .review-workspace-header__year {
    display: none;
  }
}
</style>
