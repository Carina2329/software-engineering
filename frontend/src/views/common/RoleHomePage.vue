<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { useWorkspaceRole } from '../../composables/useWorkspaceRole'

interface HomeLink {
  title: string
  description: string
  label: string
  to: string
}

interface RoleHomeContent {
  tag: string
  title: string
  summary: string
  description: string
  actionLabel: string | null
  actionTo: string | null
  steps: string[]
}

const router = useRouter()
const { auth, role, roleLabel } = useWorkspaceRole()

const contestManagePermissions = [
  'contest:create',
  'contest:update',
  'edition:create',
  'edition:update',
  'edition:publish',
  'edition:milestone:create',
  'edition:milestone:update',
]

const canManageContest = computed(
  () => contestManagePermissions.some((permission) => auth.can(permission)),
)
const canManageRegistration = computed(
  () => auth.can('team:approve') || auth.can('team:eligibility:manage'),
)
const reviewManagePermissions = [
  'review:rubric:list',
  'review:assignment:list',
  'review:assignment:create',
  'review:progress:view',
  'review:result:view',
]
const canManageReviews = computed(
  () => reviewManagePermissions.some((permission) => auth.can(permission)),
)

const greeting = computed(() => {
  const hour = Number(new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Asia/Shanghai',
    hour: '2-digit',
    hourCycle: 'h23',
  }).format(new Date()))
  if (hour < 12) return '上午好'
  if (hour < 18) return '下午好'
  return '晚上好'
})

const homeContent = computed<RoleHomeContent>(() => {
  if (role.value === 'STUDENT') {
    return {
      tag: '开始参赛',
      title: '浏览正在开放的赛事',
      summary: '从竞赛中心选择届次，继续报名或提交作品。',
      description: '先确认报名时间和参赛资格，再进入具体届次完成组队与报名。',
      actionLabel: '浏览竞赛',
      actionTo: '/contests',
      steps: ['选择竞赛届次', '组队并完成报名', '从队伍进入作品提交'],
    }
  }

  if (role.value === 'TEACHER') {
    return {
      tag: '教师工作',
      title: '选择需要处理的竞赛届次',
      summary: '按届次处理报名确认，并查看自己指导的队伍。',
      description: '不同届次的报名确认相互独立，进入具体届次后继续处理。',
      actionLabel: '开始报名确认',
      actionTo: '/team-approvals',
      steps: ['选择竞赛届次', '处理待确认报名', '查看指导队伍与作品'],
    }
  }

  if (role.value === 'ADMIN') {
    if (canManageRegistration.value) {
      return {
        tag: '管理任务',
        title: '处理报名审核',
        summary: '以下入口按你的权限显示，可直接进入已开放的管理任务。',
        description: '先选择竞赛届次，再处理报名终审和比赛资格名单。',
        actionLabel: '进入报名审核',
        actionTo: '/admin/team-registration',
        steps: ['选择竞赛届次', '处理待审核报名', '继续维护资格名单'],
      }
    }
    if (canManageContest.value) {
      return {
        tag: '管理任务',
        title: '处理赛事配置',
        summary: '以下入口按你的权限显示，可直接进入已开放的管理任务。',
        description: '维护竞赛、届次、赛道和赛程节点，并确认发布前的配置。',
        actionLabel: '进入赛事配置',
        actionTo: '/admin/contests',
        steps: ['选择竞赛', '检查届次配置', '完成发布前确认'],
      }
    }
    if (canManageReviews.value) {
      return {
        tag: '评审运行',
        title: '处理评委分配与评审进度',
        summary: '以下入口按你的权限显示，可直接进入已开放的评审运行步骤。',
        description: '选择竞赛届次，检查评分准备状态，继续分配评委并查看评审进度。',
        actionLabel: '进入作品与评审',
        actionTo: '/admin/reviews',
        steps: ['选择竞赛与届次', '完成评委分配', '查看评审进度与结果'],
      }
    }
    return {
      tag: '管理任务',
      title: '进入组织与权限',
      summary: '以下入口按你的权限显示，可直接进入已开放的管理任务。',
      description: '查看当前管理员角色开放的组织管理或账号权限功能。',
      actionLabel: '进入组织与权限',
      actionTo: '/admin',
      steps: ['选择要处理的功能', '完成审核或配置', '回到管理列表继续处理'],
    }
  }

  if (role.value === 'REVIEWER') {
    return {
      tag: '评审工作',
      title: '评审任务入口暂未开放',
      summary: '评分任务开放后，这里会集中展示待处理评审。',
      description: '评分业务上线后，你可以从分配任务进入匿名材料并完成评分确认。',
      actionLabel: null,
      actionTo: null,
      steps: ['等待任务分配', '阅读匿名材料', '保存并确认评分'],
    }
  }

  return {
    tag: '当前账号',
    title: '暂无可用业务入口',
    summary: '当前账号还没有匹配到可用业务入口。',
    description: '请联系管理员确认角色和权限。',
    actionLabel: null,
    actionTo: null,
    steps: ['确认账号角色', '联系管理员补充权限', '重新进入平台'],
  }
})

const quickLinks = computed<HomeLink[]>(() => {
  if (role.value === 'STUDENT') {
    if (!auth.can('team:list')) return []
    return [
      {
        title: '我的队伍',
        description: '查看当前届次的队伍、报名状态和作品入口。',
        label: '查看队伍',
        to: '/teams',
      },
    ]
  }

  if (role.value === 'TEACHER') {
    const links: HomeLink[] = []
    if (auth.can('team:approve')) {
      links.push({
        title: '报名确认',
        description: '处理学生提交的报名确认请求。',
        label: '进入报名确认',
        to: '/team-approvals',
      })
    }
    if (auth.can('team:list')) {
      links.push({
        title: '指导队伍',
        description: '查看自己指导的队伍和报名进度。',
        label: '查看指导队伍',
        to: '/teams',
      })
    }
    return links
  }

  if (role.value === 'ADMIN') {
    const links: HomeLink[] = []
    if (canManageRegistration.value) {
      links.push({
        title: '报名组织',
        description: '处理报名终审和比赛资格名单。',
        label: '进入报名组织',
        to: '/admin/team-registration',
      })
    }
    if (canManageContest.value) {
      links.push({
        title: '赛事配置',
        description: '维护竞赛、届次、赛道和赛程节点。',
        label: '进入赛事配置',
        to: '/admin/contests',
      })
    }
    if (canManageReviews.value) {
      links.push({
        title: '作品与评审',
        description: '分配评委、查看评审进度和已完成的评审结果。',
        label: '进入作品与评审',
        to: '/admin/reviews',
      })
    }
    if (auth.can('dashboard:view')) {
      links.push({
        title: '平台总览',
        description: '查看平台运行状态、角色分布和近期节点。',
        label: '查看总览',
        to: '/dashboard',
      })
    }
    if (links.length === 0) {
      links.push({
        title: '组织与权限',
        description: '查看当前管理员角色开放的组织和权限功能。',
        label: '进入组织与权限',
        to: '/admin',
      })
    }
    return links
  }

  return []
})
</script>

<template>
  <div class="role-home">
    <header class="role-home__header">
      <div>
        <p class="role-home__eyebrow">{{ roleLabel }}</p>
        <h1>{{ auth.displayName }}，{{ greeting }}</h1>
        <p>{{ homeContent.summary }}</p>
      </div>
    </header>

    <section class="focus-panel" aria-labelledby="focus-title">
      <div class="focus-panel__copy">
        <span class="focus-panel__tag">{{ homeContent.tag }}</span>
        <h2 id="focus-title">{{ homeContent.title }}</h2>
        <p>{{ homeContent.description }}</p>
        <el-button
          v-if="homeContent.actionLabel && homeContent.actionTo"
          type="primary"
          @click="router.push(homeContent.actionTo)"
        >
          {{ homeContent.actionLabel }}
        </el-button>
      </div>

      <ol class="workflow" aria-label="建议操作顺序">
        <li v-for="(step, index) in homeContent.steps" :key="step">
          <span>{{ index + 1 }}</span>
          <strong>{{ step }}</strong>
        </li>
      </ol>
    </section>

    <section v-if="quickLinks.length > 0" class="quick-section" aria-labelledby="quick-title">
      <div class="section-heading">
        <div>
          <h2 id="quick-title">常用操作</h2>
        </div>
      </div>
      <div class="quick-list">
        <article v-for="item in quickLinks" :key="item.to" class="quick-row">
          <div>
            <h3>{{ item.title }}</h3>
            <p>{{ item.description }}</p>
          </div>
          <el-button @click="router.push(item.to)">{{ item.label }}</el-button>
        </article>
      </div>
    </section>
  </div>
</template>

<style scoped>
.role-home {
  width: min(1240px, 100%);
  margin: 0 auto;
  padding: clamp(32px, 5vw, 64px) var(--space-6) 80px;
  box-sizing: border-box;
}

.role-home__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-6);
  margin-bottom: var(--space-8);
}

.role-home__eyebrow {
  margin: 0 0 var(--space-2);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.role-home h1 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: clamp(30px, 4vw, 42px);
  font-weight: var(--font-weight-medium);
  letter-spacing: -0.03em;
  line-height: 1.2;
}

.role-home__header p:last-child {
  max-width: 72ch;
  margin: var(--space-3) 0 0;
  color: var(--color-text-secondary);
  line-height: var(--line-height-relaxed);
}

.focus-panel {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(260px, 0.65fr);
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  gap: var(--space-6);
  padding: clamp(24px, 4vw, 40px);
  border: 1px solid #c8d8d1;
  border-radius: 24px 24px 24px 7px;
  background:
    linear-gradient(135deg, rgb(255 255 255 / 0.97), rgb(238 245 241 / 0.94)),
    var(--color-bg-surface);
  box-shadow: var(--shadow-md);
}

.focus-panel__tag {
  display: inline-flex;
  min-height: 26px;
  align-items: center;
  padding: 0 10px;
  border-radius: var(--radius-pill);
  color: var(--color-warning-text);
  background: #fbf2df;
  font-size: var(--font-size-xs);
}

.focus-panel h2 {
  max-width: 24ch;
  margin: var(--space-4) 0 var(--space-3);
  color: var(--color-text-primary);
  font-size: clamp(26px, 3vw, 38px);
  font-weight: var(--font-weight-medium);
  line-height: 1.3;
}

.focus-panel__copy p {
  max-width: 62ch;
  margin: 0 0 var(--space-6);
  color: var(--color-text-secondary);
  line-height: var(--line-height-relaxed);
}

.focus-panel__copy {
  min-width: 0;
}

.focus-panel :deep(.el-button) {
  width: fit-content;
  min-height: 44px;
  max-width: 100%;
  padding: 0 var(--space-5);
}

.workflow {
  display: grid;
  align-content: center;
  gap: 0;
  margin: 0;
  padding: 0;
  border-left: 1px solid var(--color-border);
  padding-left: var(--space-6);
  list-style: none;
}

.workflow li {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  min-height: 58px;
  border-bottom: 1px solid var(--color-border-light);
  color: var(--color-text-secondary);
}

.workflow li:last-child {
  border-bottom: 0;
}

.workflow span {
  display: grid;
  width: 28px;
  height: 28px;
  flex: 0 0 auto;
  place-items: center;
  border: 1px solid var(--color-control-border);
  border-radius: 50%;
  color: var(--color-primary);
  background: var(--color-bg-surface);
  font-size: var(--font-size-xs);
}

.workflow strong {
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
}

.quick-section {
  margin-top: var(--space-8);
}

.section-heading {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-4);
  margin-bottom: var(--space-4);
}

.section-heading h2 {
  margin: 0;
  font-size: var(--font-size-lg);
}

.quick-list {
  width: 100%;
  min-width: 0;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
  box-sizing: border-box;
}

.quick-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--space-5);
  width: 100%;
  min-width: 0;
  min-height: 92px;
  padding: var(--space-4) var(--space-5);
  box-sizing: border-box;
}

.quick-row > div {
  min-width: 0;
}

.quick-row + .quick-row {
  border-top: 1px solid var(--color-border);
}

.quick-row h3 {
  margin: 0;
  font-size: var(--font-size-base);
}

.quick-row p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.quick-row :deep(.el-button) {
  min-width: 104px;
  min-height: 44px;
  max-width: 100%;
  height: auto;
  width: auto;
  line-height: var(--line-height-normal);
}

@media (max-width: 900px) {
  .focus-panel {
    grid-template-columns: 1fr;
  }

  .workflow {
    padding-left: 0;
    border-left: 0;
  }
}

@media (max-width: 640px) {
  .role-home {
    padding: var(--space-6) var(--space-4) 56px;
  }

  .role-home__header {
    margin-bottom: var(--space-6);
  }

  .focus-panel {
    padding: var(--space-5);
    border-radius: var(--radius-lg);
  }

  .quick-row {
    grid-template-columns: 1fr;
    align-items: start;
  }

  .quick-row :deep(.el-button) {
    width: 100%;
    min-width: 0;
  }
}
</style>
