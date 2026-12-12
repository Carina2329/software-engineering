<script setup lang="ts">
import PageHeader from '../../components/common/PageHeader.vue'
import ProfileEditorCard from './components/ProfileEditorCard.vue'
</script>

<template>
  <div class="profile-page">
    <PageHeader
      title="个人资料"
    />
    <ProfileEditorCard variant="page" />
  </div>
</template>

<style scoped>
.profile-page {
  display: grid;
  gap: var(--space-6);
  width: min(1120px, 100%);
  margin: 0 auto;
  padding: clamp(24px, 4vw, 48px) var(--space-4) 80px;
}
</style>
