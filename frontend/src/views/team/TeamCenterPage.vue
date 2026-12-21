<script setup lang="ts">
/**
 * 队伍中心角色分流页：教师工作区渲染 TeacherGuidedTeamsPage，其他学生身份渲染 StudentTeamCenterPage。
 */
import { useWorkspaceRole } from '../../composables/useWorkspaceRole'
import TeacherGuidedTeamsPage from '../teacher/TeacherGuidedTeamsPage.vue'
import StudentTeamCenterPage from '../student/StudentTeamCenterPage.vue'

const { role } = useWorkspaceRole()
</script>

<template>
  <TeacherGuidedTeamsPage v-if="role === 'TEACHER'" />
  <StudentTeamCenterPage v-else />
</template>
