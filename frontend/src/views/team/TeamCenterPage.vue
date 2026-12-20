<script setup lang="ts">
import { useWorkspaceRole } from '../../composables/useWorkspaceRole'
import TeacherGuidedTeamsPage from '../teacher/TeacherGuidedTeamsPage.vue'
import StudentTeamCenterPage from '../student/StudentTeamCenterPage.vue'

const { role } = useWorkspaceRole()
</script>

<template>
  <TeacherGuidedTeamsPage v-if="role === 'TEACHER'" />
  <StudentTeamCenterPage v-else />
</template>
