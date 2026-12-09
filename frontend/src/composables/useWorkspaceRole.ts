import { computed } from 'vue'
import { useAuthStore } from '../stores/auth'
import type { UserProfile } from '../types/auth'

export type WorkspaceRole = 'STUDENT' | 'TEACHER' | 'REVIEWER' | 'ADMIN' | 'OTHER'

const ROLE_PRIORITY: Array<Exclude<WorkspaceRole, 'OTHER'>> = [
  'ADMIN',
  'TEACHER',
  'REVIEWER',
  'STUDENT',
]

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
  const explicitType = ROLE_PRIORITY.find((role) => role === userType)
  if (explicitType) return explicitType

  return ROLE_PRIORITY.find((role) => roles.includes(role)) ?? 'OTHER'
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
