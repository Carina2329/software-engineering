<script setup lang="ts">
/**
 * 个人资料页（路由 /profile 或各角色“个人资料”入口）。
 * 职责：只负责整页外壳（PageHeader 标题 + 居中容器），
 * 真正的“查询 EP-003 → 编辑 → PATCH EP-004 保存（乐观锁 + 幂等）”逻辑全部在 ProfileEditorCard 中；
 * 这里以 variant="page" 传入，使卡片展示整页概览头部（头像/姓名/角色标签/登录账号/学校归属）。
 */
import PageHeader from '../../components/common/PageHeader.vue'
import ProfileEditorCard from './components/ProfileEditorCard.vue'
</script>

<template>
  <!-- 整页布局：标题栏 + 个人档案编辑卡片（page 形态） -->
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
