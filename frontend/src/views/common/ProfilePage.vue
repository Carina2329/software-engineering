<script setup lang="ts">
import { useRouter } from 'vue-router'
import PageHeader from '../../components/common/PageHeader.vue'
import ProfileEditorCard from './components/ProfileEditorCard.vue'

const router = useRouter()
</script>

<template>
  <div class="profile-page">
    <PageHeader
      title="个人资料"
      subtitle="查看和更新当前账号允许修改的基础信息。"
      back-label="返回首页"
      show-back
      @back="router.push('/')"
    />
    <ProfileEditorCard />
  </div>
</template>

<style scoped>
.profile-page {
  display: grid;
  gap: var(--space-6);
  width: min(920px, 100%);
  margin: 0 auto;
  padding: clamp(24px, 4vw, 48px) var(--space-4) 80px;
}
</style>
