import { computed } from 'vue'
import { useAuthStore } from '../stores/auth'
import type { UserProfile } from '../types/auth'

export type WorkspaceRole = 'STUDENT' | 'TEACHER' | 'REVIEWER' | 'ADMIN' | 'OTHER'

const ADMIN_ROLES = [
  'ADMIN',
  'SCHOOL_ADMIN',
  'PROVINCE_ADMIN',
  'NATIONAL_ADMIN',
  'EVENT_MANAGER',
] as const

const ROLE_LABELS: Record<WorkspaceRole, string> = {
  STUDENT: '学生',
  TEACHER: '教师',
  REVIEWER: '评委',
  ADMIN: '管理员',
  OTHER: '用户',
}

export function resolveWorkspaceRole(
  userType: UserProfile['user_type'],
  roles: string[],
): WorkspaceRole {
  const currentRoles = new Set([
    ...(userType ? [userType] : []),
    ...roles,
  ])

  if (ADMIN_ROLES.some((role) => currentRoles.has(role))) return 'ADMIN'
  if (currentRoles.has('TEACHER')) return 'TEACHER'
  if (currentRoles.has('REVIEWER')) return 'REVIEWER'
  if (currentRoles.has('STUDENT')) return 'STUDENT'
  return 'OTHER'
}

export function useWorkspaceRole() {
  const auth = useAuthStore()
  const role = computed(() => resolveWorkspaceRole(auth.user?.user_type, auth.roles))
  const roleLabel = computed(() => ROLE_LABELS[role.value])

  return {
    auth,
    role,
    roleLabel,
  }
}
