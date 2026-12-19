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

export function resolveWorkspaceRoleLabels(
  userType: UserProfile['user_type'],
  roles: string[],
): string[] {
  const currentRoles = new Set([
    ...(userType ? [userType] : []),
    ...roles,
  ])

  if (ADMIN_ROLES.some((role) => currentRoles.has(role))) {
    return ['管理员']
  }

  const labels: string[] = []
  if (currentRoles.has('TEACHER')) labels.push('教师')
  if (currentRoles.has('REVIEWER')) labels.push('评委')
  if (labels.length > 0) return labels
  if (currentRoles.has('STUDENT')) return ['学生']
  return ['用户']
}

export function useWorkspaceRole() {
  const auth = useAuthStore()
  const role = computed(() => resolveWorkspaceRole(auth.user?.user_type, auth.roles))
  const roleLabel = computed(() => {
    if (auth.roles.length === 0 && !auth.user?.user_type) {
      return ROLE_LABELS[role.value]
    }
    return resolveWorkspaceRoleLabels(auth.user?.user_type, auth.roles).join(' · ')
  })

  return {
    auth,
    role,
    roleLabel,
  }
}
