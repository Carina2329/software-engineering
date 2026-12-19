<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useWorkspaceRole } from '../../composables/useWorkspaceRole'
import PageState from '../../components/common/PageState.vue'
import {
  getReviewerTaskErrorMessage,
  listReviewAssignments,
} from '../../api/review'
import { listTeacherWorkEditions } from '../../api/team'
import {
  EDITION_STATUS_LABELS,
  formatContestDateTime,
} from '../../types/contest'
import type { ReviewAssignmentItem } from '../../types/review'
import type { TeacherWorkEditionItem } from '../../types/team'
import { getTeacherErrorMessage } from '../teacher/teacherUi'
import {
  anonymousWorkTitle,
  reviewTaskActionLabel,
} from '../reviewer/reviewTaskHelpers'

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

const reviewerLoading = ref(false)
const reviewerLoaded = ref(false)
const reviewerError = ref('')
const reviewerOpenTasks = ref<ReviewAssignmentItem[]>([])

const teacherLoading = ref(false)
const teacherLoaded = ref(false)
const teacherError = ref('')
const teacherWorkEditions = ref<TeacherWorkEditionItem[]>([])
let teacherRequestSequence = 0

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
const canOpenReviewerTasks = computed(() => (
  auth.hasRole('REVIEWER')
  && auth.can('review:assignment:list')
  && role.value !== 'ADMIN'
))
const showTeacherReviewerSection = computed(() => (
  role.value === 'TEACHER' && canOpenReviewerTasks.value
))
const reviewerActionableTasks = computed(() => (
  [...reviewerOpenTasks.value]
    .filter((item) => item.status === 'PENDING' || item.status === 'IN_PROGRESS')
    .sort((left, right) => {
      const leftDeadline = left.publish_start
        ? new Date(left.publish_start).getTime()
        : Number.POSITIVE_INFINITY
      const rightDeadline = right.publish_start
        ? new Date(right.publish_start).getTime()
        : Number.POSITIVE_INFINITY
      return leftDeadline - rightDeadline
    })
))
const reviewerNextTask = computed(() => reviewerActionableTasks.value[0] ?? null)
const reviewerPendingCount = computed(() => (
  reviewerActionableTasks.value.filter((item) => item.status === 'PENDING').length
))
const reviewerProgressCount = computed(() => (
  reviewerActionableTasks.value.filter((item) => item.status === 'IN_PROGRESS').length
))
const reviewerNearestDeadline = computed(() => {
  const value = reviewerNextTask.value?.publish_start
  return value ? formatContestDateTime(value) : '暂无截止时间'
})
const reviewerFocusTitle = computed(() => {
  const task = reviewerNextTask.value
  if (!task) return '当前没有待处理评审'
  const title = anonymousWorkTitle(task.work_title, task.submission_id)
  return task.status === 'IN_PROGRESS'
    ? `继续完成《${title}》`
    : `开始评审《${title}》`
})
const reviewerFocusDescription = computed(() => {
  const task = reviewerNextTask.value
  if (!task) {
    return '已分配的评审任务已处理完成。你仍可进入评审任务查看已确认记录。'
  }
  const context = [task.contest_name, task.edition_name].filter(Boolean).join(' / ')
  const progress = `已评 ${task.completed_dimensions} / ${task.total_dimensions} 项`
  return `${context || '当前竞赛'} · ${progress} · 最近截止 ${reviewerNearestDeadline.value}`
})
const reviewerFocusAction = computed(() => {
  const task = reviewerNextTask.value
  if (!task) return '查看全部评审任务'
  const label = reviewTaskActionLabel(task)
  if (label === '查看结果') return '查看评审任务'
  return label
})

const teacherPendingTotal = computed(() => (
  teacherWorkEditions.value.reduce(
    (total, item) => total + item.pending_approval_count,
    0,
  )
))

const teacherGuidedTotal = computed(() => (
  teacherWorkEditions.value.reduce(
    (total, item) => total + item.guided_team_count,
    0,
  )
))

const teacherFocusEdition = computed<TeacherWorkEditionItem | null>(() => {
  const pending = auth.can('team:approve')
    ? teacherWorkEditions.value.find((item) => item.pending_approval_count > 0)
    : null
  if (pending) return pending
  if (auth.can('team:list')) {
    return teacherWorkEditions.value.find((item) => item.guided_team_count > 0)
      ?? null
  }
  return teacherWorkEditions.value[0] ?? null
})

const teacherFocusHasPending = computed(() => Boolean(
  teacherFocusEdition.value
  && teacherFocusEdition.value.pending_approval_count > 0
  && auth.can('team:approve'),
))

const teacherSecondaryEdition = computed(() => {
  const focusId = teacherFocusEdition.value?.edition_id
  return teacherWorkEditions.value.find((item) => (
    item.edition_id !== focusId
    && item.guided_team_count > 0
    && auth.can('team:list')
  )) ?? null
})

const teacherSecondaryText = computed(() => {
  const item = teacherSecondaryEdition.value
  if (!item) return '暂无其他指导届次'
  return `${item.edition_name} · 指导 ${item.guided_team_count} 支`
})

const teacherFocusTitle = computed(() => {
  const item = teacherFocusEdition.value
  if (!item) return '当前没有教师待办'
  return teacherFocusHasPending.value ? '处理报名确认' : '查看指导队伍'
})

const teacherFocusDescription = computed(() => {
  const item = teacherFocusEdition.value
  if (!item) return '当前没有需要确认的报名或正在指导的队伍。'
  if (teacherFocusHasPending.value) {
    return `${item.edition_name} · 当前有 ${item.pending_approval_count} 支队伍等待确认。`
  }
  return `${item.edition_name} · 正在指导 ${item.guided_team_count} 支队伍。`
})

const teacherFocusActionLabel = computed(() => {
  const item = teacherFocusEdition.value
  if (!item) return ''
  if (teacherFocusHasPending.value) return '开始报名确认'
  if (item.guided_team_count > 0 && auth.can('team:list')) return '查看指导队伍'
  return ''
})

const teacherHomeSummary = computed(() => {
  if (teacherLoading.value && !teacherLoaded.value) return '正在整理你的教师工作。'
  if (teacherError.value) return '教师工作暂时无法加载。'
  if (teacherPendingTotal.value > 0) {
    return `当前有 ${teacherPendingTotal.value} 支队伍等待确认，优先处理报名确认。`
  }
  if (teacherGuidedTotal.value > 0) {
    return `当前没有待确认报名，可以查看正在指导的 ${teacherGuidedTotal.value} 支队伍。`
  }
  return '当前没有待确认报名或正在指导的队伍。'
})

onMounted(() => {
  if (role.value === 'REVIEWER' || showTeacherReviewerSection.value) {
    void loadReviewerHome()
  }
  if (role.value === 'TEACHER') {
    void loadTeacherHome()
  }
})

async function loadReviewerHome(): Promise<void> {
  reviewerLoading.value = true
  reviewerError.value = ''
  try {
    const [pending, inProgress] = await Promise.all([
      loadAllReviewerTasks('PENDING'),
      loadAllReviewerTasks('IN_PROGRESS'),
    ])
    reviewerOpenTasks.value = [...pending, ...inProgress]
    reviewerLoaded.value = true
  } catch (error) {
    reviewerError.value = getReviewerTaskErrorMessage(
      error,
      '评审任务暂时加载失败，请稍后重试。',
    )
  } finally {
    reviewerLoading.value = false
  }
}

async function loadAllReviewerTasks(
  status: 'PENDING' | 'IN_PROGRESS',
): Promise<ReviewAssignmentItem[]> {
  const items: ReviewAssignmentItem[] = []
  let page = 1
  while (true) {
    const result = await listReviewAssignments({ status, page, size: 100 })
    items.push(...result.items)
    if (!result.has_more || result.items.length === 0) break
    page += 1
  }
  return items
}

async function loadTeacherHome(): Promise<void> {
  const sequence = ++teacherRequestSequence
  teacherLoading.value = true
  teacherError.value = ''
  try {
    const result = await listTeacherWorkEditions()
    if (sequence !== teacherRequestSequence) return
    teacherWorkEditions.value = result.items
    teacherLoaded.value = true
  } catch (error) {
    if (sequence !== teacherRequestSequence) return
    teacherWorkEditions.value = []
    teacherError.value = getTeacherErrorMessage(
      error,
      '教师工作暂时加载失败，请稍后重试。',
    )
    teacherLoaded.value = true
  } finally {
    if (sequence === teacherRequestSequence) {
      teacherLoading.value = false
    }
  }
}

function openTeacherFocus(): void {
  const item = teacherFocusEdition.value
  if (!item) return
  if (teacherFocusHasPending.value) {
    void router.push({
      name: 'team-approvals',
      query: { edition_id: item.edition_id },
    })
    return
  }
  if (auth.can('team:list')) {
    void router.push({
      name: 'teams',
      query: { edition_id: item.edition_id },
    })
  }
}

function teacherEditionSummary(item: TeacherWorkEditionItem): string {
  const parts: string[] = []
  if (auth.can('team:approve') && item.pending_approval_count > 0) {
    parts.push(`待确认 ${item.pending_approval_count} 支`)
  }
  if (auth.can('team:list') && item.guided_team_count > 0) {
    parts.push(`指导 ${item.guided_team_count} 支`)
  }
  return parts.join(' · ') || '暂无可处理工作'
}

function teacherEditionActionLabel(item: TeacherWorkEditionItem): string {
  if (auth.can('team:approve') && item.pending_approval_count > 0) {
    return '处理报名确认'
  }
  if (auth.can('team:list') && item.guided_team_count > 0) {
    return '查看指导队伍'
  }
  return ''
}

function openTeacherEdition(item: TeacherWorkEditionItem): void {
  if (auth.can('team:approve') && item.pending_approval_count > 0) {
    void router.push({
      name: 'team-approvals',
      query: { edition_id: item.edition_id },
    })
    return
  }
  if (auth.can('team:list') && item.guided_team_count > 0) {
    void router.push({
      name: 'teams',
      query: { edition_id: item.edition_id },
    })
  }
}

function openReviewerTask(task: ReviewAssignmentItem): void {
  void router.push({
    name: 'reviewer-task-detail',
    params: { assignmentId: task.id },
    query: { from: '/reviews' },
  })
}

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
    const actionable = reviewerActionableTasks.value.length
    return {
      tag: '评审工作',
      title: reviewerFocusTitle.value,
      summary: actionable > 0
        ? `当前有 ${actionable} 项待处理评审，优先处理临近截止的任务。`
        : '查看待处理评审、最近截止时间和继续评分入口。',
      description: reviewerFocusDescription.value,
      actionLabel: null,
      actionTo: null,
      steps: ['查看待处理任务', '阅读匿名材料并评分', '保存后最终确认'],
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

const pageSummary = computed(() => (
  role.value === 'TEACHER' ? teacherHomeSummary.value : homeContent.value.summary
))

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

  if (role.value === 'ADMIN') {
    const links: HomeLink[] = []
    if (canManageRegistration.value) {
      links.push({
        title: '报名与队伍',
        description: '处理报名终审和比赛资格名单。',
        label: '进入报名与队伍',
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
        <p>{{ pageSummary }}</p>
      </div>
    </header>

    <template v-if="role === 'REVIEWER'">
      <PageState
        v-if="reviewerLoading && !reviewerLoaded"
        state="loading"
        loading-text="正在整理评审任务"
      />
      <PageState
        v-else-if="reviewerError"
        state="error"
        title="评审任务暂时加载失败"
        :description="reviewerError"
        retry-text="重新加载"
        @retry="loadReviewerHome"
      />

      <template v-else>
        <section class="focus-panel reviewer-focus" aria-labelledby="focus-title">
          <div class="focus-panel__copy">
            <span class="focus-panel__tag">{{ homeContent.tag }}</span>
            <h2 id="focus-title">{{ homeContent.title }}</h2>
            <p>{{ homeContent.description }}</p>
            <el-button
              v-if="reviewerNextTask"
              type="primary"
              @click="openReviewerTask(reviewerNextTask)"
            >
              {{ reviewerFocusAction }}
            </el-button>
            <el-button
              v-else
              type="primary"
              @click="router.push('/reviews')"
            >
              {{ reviewerFocusAction }}
            </el-button>
          </div>

          <dl class="reviewer-metrics" aria-label="评审待办摘要">
            <div>
              <dt>待开始</dt>
              <dd>{{ reviewerPendingCount }}</dd>
            </div>
            <div>
              <dt>评分中</dt>
              <dd>{{ reviewerProgressCount }}</dd>
            </div>
            <div class="reviewer-metrics__deadline">
              <dt>最近截止</dt>
              <dd>{{ reviewerNearestDeadline }}</dd>
            </div>
          </dl>
        </section>

        <section
          v-if="reviewerActionableTasks.length > 0"
          class="quick-section"
          aria-labelledby="reviewer-todo-title"
        >
          <div class="section-heading">
            <div>
              <h2 id="reviewer-todo-title">待处理评审</h2>
            </div>
            <el-button link type="primary" @click="router.push('/reviews')">
              查看全部 {{ reviewerActionableTasks.length }} 项
            </el-button>
          </div>
          <div class="quick-list">
            <article
              v-for="task in reviewerActionableTasks.slice(0, 3)"
              :key="task.id"
              class="quick-row reviewer-task-row"
            >
              <div>
                <p class="reviewer-task-row__context">
                  {{ task.contest_name || '未记录竞赛' }} / {{ task.edition_name || '未记录届次' }}
                </p>
                <h3>{{ anonymousWorkTitle(task.work_title, task.submission_id) }}</h3>
                <p>
                  已评 {{ task.completed_dimensions }} / {{ task.total_dimensions }} 项
                  · 截止 {{ formatContestDateTime(task.publish_start) }}
                </p>
              </div>
              <el-button @click="openReviewerTask(task)">
                {{ reviewTaskActionLabel(task) }}
              </el-button>
            </article>
          </div>
        </section>
      </template>
    </template>

    <template v-else-if="role === 'TEACHER'">
      <PageState
        v-if="teacherLoading && !teacherLoaded"
        state="loading"
        loading-text="正在整理教师工作"
      />
      <PageState
        v-else-if="teacherError"
        state="error"
        title="教师工作暂时加载失败"
        :description="teacherError"
        retry-text="重新加载"
        @retry="loadTeacherHome"
      />

      <template v-else>
        <section
          class="focus-panel reviewer-focus"
          aria-labelledby="teacher-focus-title"
        >
          <div class="focus-panel__copy">
            <span class="focus-panel__tag">教师工作</span>
            <h2 id="teacher-focus-title">{{ teacherFocusTitle }}</h2>
            <p>{{ teacherFocusDescription }}</p>
            <el-button
              v-if="teacherFocusActionLabel"
              type="primary"
              @click="openTeacherFocus"
            >
              {{ teacherFocusActionLabel }}
            </el-button>
          </div>

          <dl class="reviewer-metrics" aria-label="教师待办摘要">
            <div>
              <dt>待确认</dt>
              <dd>{{ teacherPendingTotal }}</dd>
            </div>
            <div>
              <dt>指导队伍</dt>
              <dd>{{ teacherGuidedTotal }}</dd>
            </div>
            <div class="reviewer-metrics__deadline">
              <dt>其他指导届次</dt>
              <dd>{{ teacherSecondaryText }}</dd>
            </div>
          </dl>
        </section>

        <section
          v-if="teacherWorkEditions.length > 0"
          class="quick-section"
          aria-labelledby="teacher-editions-title"
        >
          <div class="section-heading">
            <div>
              <h2 id="teacher-editions-title">我的届次</h2>
            </div>
            <el-button link type="primary" @click="router.push('/contests')">
              浏览全部竞赛
            </el-button>
          </div>
          <div class="quick-list">
            <article
              v-for="item in teacherWorkEditions"
              :key="item.edition_id"
              class="quick-row teacher-edition-row"
            >
              <div>
                <p class="teacher-edition-row__context">
                  {{ item.contest_name }} · {{ EDITION_STATUS_LABELS[item.edition_status] }}
                </p>
                <h3>{{ item.edition_name }}</h3>
                <p>{{ teacherEditionSummary(item) }}</p>
              </div>
              <el-button
                v-if="teacherEditionActionLabel(item)"
                @click="openTeacherEdition(item)"
              >
                {{ teacherEditionActionLabel(item) }}
              </el-button>
            </article>
          </div>
        </section>
      </template>
    </template>

    <template v-else>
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
    </template>

    <section
      v-if="showTeacherReviewerSection"
      class="quick-section"
      aria-labelledby="teacher-reviewer-title"
    >
      <div class="section-heading">
        <div>
          <h2 id="teacher-reviewer-title">评审待办</h2>
        </div>
        <el-button link type="primary" @click="router.push('/reviews')">
          查看全部评审任务
        </el-button>
      </div>

      <PageState
        v-if="reviewerLoading && !reviewerLoaded"
        state="loading"
        loading-text="正在整理评审任务"
      />
      <PageState
        v-else-if="reviewerError"
        state="error"
        title="评审任务暂时加载失败"
        :description="reviewerError"
        retry-text="重新加载"
        @retry="loadReviewerHome"
      />
      <div
        v-else-if="reviewerActionableTasks.length > 0"
        class="quick-list"
      >
        <article
          v-for="task in reviewerActionableTasks.slice(0, 3)"
          :key="task.id"
          class="quick-row reviewer-task-row"
        >
          <div>
            <p class="reviewer-task-row__context">
              {{ task.contest_name || '未记录竞赛' }} / {{ task.edition_name || '未记录届次' }}
            </p>
            <h3>{{ anonymousWorkTitle(task.work_title, task.submission_id) }}</h3>
            <p>
              已评 {{ task.completed_dimensions }} / {{ task.total_dimensions }} 项
              · 截止 {{ task.publish_start ? formatContestDateTime(task.publish_start) : '暂无截止时间' }}
            </p>
          </div>
          <el-button @click="openReviewerTask(task)">
            {{ reviewTaskActionLabel(task) }}
          </el-button>
        </article>
      </div>
      <div v-else class="quick-list teacher-reviewer-empty">
        <span>当前没有待处理评审任务。</span>
        <el-button @click="router.push('/reviews')">进入评审任务</el-button>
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

.reviewer-focus {
  grid-template-columns: minmax(0, 1.25fr) minmax(320px, 0.75fr);
}

.reviewer-focus h2 {
  max-width: none;
  text-wrap: balance;
}

.reviewer-metrics {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-content: center;
  gap: var(--space-3);
  min-width: 0;
  margin: 0;
  padding-left: var(--space-6);
  border-left: 1px solid var(--color-border);
}

.reviewer-metrics div {
  min-width: 0;
  padding: var(--space-4);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  background: rgb(255 255 255 / 0.72);
}

.reviewer-metrics__deadline {
  grid-column: 1 / -1;
}

.reviewer-metrics dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.reviewer-metrics dd {
  margin: var(--space-1) 0 0;
  color: var(--color-text-primary);
  font-size: 26px;
  font-weight: var(--font-weight-semibold);
  font-variant-numeric: tabular-nums lining-nums;
  line-height: 1.25;
  overflow-wrap: anywhere;
}

.reviewer-metrics__deadline dd {
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.reviewer-task-row__context {
  margin: 0 0 var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
}

.teacher-edition-row__context {
  margin: 0 0 var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.reviewer-task-row h3 {
  overflow-wrap: anywhere;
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

.teacher-reviewer-empty {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  min-height: 84px;
  padding: var(--space-4) var(--space-5);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

@media (max-width: 900px) {
  .focus-panel {
    grid-template-columns: 1fr;
  }

  .reviewer-focus {
    grid-template-columns: 1fr;
  }

  .reviewer-metrics {
    padding-top: var(--space-5);
    padding-left: 0;
    border-top: 1px solid var(--color-border);
    border-left: 0;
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

  .teacher-reviewer-empty {
    align-items: stretch;
    flex-direction: column;
  }

  .teacher-reviewer-empty :deep(.el-button) {
    width: 100%;
  }

  .section-heading {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>
