import { describe, expect, it } from 'vitest'
import {
  resolveWorkspaceRole,
  resolveWorkspaceRoleLabels,
} from '../src/composables/useWorkspaceRole'
import { buildWorkspaceNavItems } from '../src/layouts/workspaceNavigation'

describe('multi-role workspace navigation', () => {
  it('keeps teacher layout while showing both role labels', () => {
    const roles = ['TEACHER', 'REVIEWER']

    expect(resolveWorkspaceRole('TEACHER', roles)).toBe('TEACHER')
    expect(resolveWorkspaceRoleLabels('TEACHER', roles)).toEqual(['教师', '评委'])
  })

  it('shows reviewer tasks for a teacher who is also a reviewer', () => {
    const roles = new Set(['TEACHER', 'REVIEWER'])
    const permissions = new Set([
      'team:approve',
      'team:list',
      'review:assignment:list',
    ])
    const routes = new Set([
      'home',
      'team-approvals',
      'teams',
      'reviewer-tasks',
    ])
    const items = buildWorkspaceNavItems(
      'TEACHER',
      (permission) => permissions.has(permission),
      (routeName) => routes.has(routeName),
      (role) => roles.has(role),
    )

    expect(items.map((item) => item.label)).toEqual([
      '首页',
      '报名确认',
      '指导队伍',
      '评审任务',
    ])
  })

  it('does not add a duplicate reviewer inbox for an admin', () => {
    const items = buildWorkspaceNavItems(
      'ADMIN',
      (permission) => permission === 'review:assignment:list',
      (routeName) => routeName === 'reviewer-tasks',
      (role) => role === 'ADMIN' || role === 'REVIEWER',
    )

    expect(items.some((item) => item.routeName === 'reviewer-tasks')).toBe(false)
  })
})
