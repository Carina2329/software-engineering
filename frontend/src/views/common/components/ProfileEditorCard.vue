<script setup lang="ts">
/**
 * 个人档案卡片/页面编辑器（个人档案 → BIZ-PROFILE-001 的前端载体，ProfilePage.vue 以 variant="page" 挂载）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>两种形态：variant='embedded'（嵌入各角色首页的卡片，带“个人档案/资料已同步”标题）与
 *       variant='page'（ProfilePage.vue 的整页形态，额外展示头像、账号、学校归属概览）。</li>
 *   <li>调用的后端接口：
 *       <ul>
 *         <li>`link` → EP-003 GET /api/v1/users/me（登录即可），读取本人档案字段 + school_* + version；</li>
 *         <li>`link` → EP-004 PATCH /api/v1/users/me（登录即可，只能改本人；请求头必带 Idempotency-Key，请求体带 version 乐观锁）；</li>
 *         <li>`link` → EP-085 GET /api/v1/schools（学校主档只读查询，仅用于学生/教师的选校下拉）。</li>
 *       </ul>
 *   </li>
 *   <li>状态分组：档案数据（profile/savedVersion/loading/loadError）、表单（form 仅含当前角色字段、formRef/rules）、
 *       保存（saving/saveError/conflictNotice）、学校归属（schoolOptions/schoolLoading/schoolOptionsLoaded/selectedSchoolId）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>加载 loadProfile</b>：调 EP-003 拿到 MyProfile → 写入 profile → applyProfileToForm 把字段回填到 form
 *       并清空当前角色不可见字段（防止切换角色后残留字段被提交）→ selectedSchoolId 回显 school_id →
 *       若角色支持学校字段且学校列表未加载过，异步加载 EP-085 学校选项。</li>
 *   <li><b>字段边界</b>：fieldKeys 由 profileFieldKeysFor(user_type) 决定（学生：姓名/学号/学院/专业/年级；
 *       教师：姓名/学院/职称；其他：姓名/学院），rules 由 PROFILE_FIELD_DEFINITIONS 动态生成（必填 + 最大长度，
 *       学号额外校验不能含空白）。前端校验规则与服务端 ProfileServiceImpl 保持一致。</li>
 *   <li><b>增量提交 buildPayload</b>：只把“trim 后与库内原值不同”的字段放进请求体，并始终带 version；
 *       选校/改校只有在“当前角色维护学校 + 状态允许修改(canChangeSchool：未选校或 REJECTED) + 选择了不同于库内的学校”
 *       时才提交 school_id（后端会经 SchoolAffiliationService 校验并把归属置为 PENDING 待审核）；
 *       没有任何变化时返回 null，点击保存只提示“没有需要保存的修改”。</li>
 *   <li><b>保存 handleSave</b>：表单校验 → buildPayload → EP-004（每次保存新生成一个 UUID 幂等键）→
 *       成功后重新 loadProfile（以服务端结果为准）并提示“资料已保存”。</li>
 *   <li><b>409 冲突的精确区分</b>：学号重复(20002) / 学校归属冲突(20001 且 message 含“学校”) / 版本冲突(20001) /
 *       未知 409 共用 HTTP 409，必须按业务码 + 文案依次判断（顺序：重复学号 → 学校冲突 → 版本冲突 → 未知 409），
 *       版本冲突时显示 conflictNotice 提示刷新后重试，绝不静默覆盖。</li>
 *   <li><b>错误存储</b>：差异、未知 409 等提示通过 profileErrorMessage 统一生成文案，同时写入 saveError 与 ElMessage.error。</li>
 * </ol>
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormItemRule, FormRules } from 'element-plus'
import {
  createProfileIdempotencyKey,
  fetchMyProfile,
  isDuplicateStudentNo,
  isProfileConflict,
  isSchoolConflict,
  isUnknownConflict,
  profileErrorMessage,
  updateMyProfile,
} from '../../../api/profile'
import { fetchSchools, schoolOptionLabel } from '../../../api/schools'
import {
  PROFILE_EMPTY_FORM,
  PROFILE_FIELD_DEFINITIONS,
  PROFILE_MESSAGES,
  PROFILE_ROLE_LABELS,
  SCHOOL_STATUS_META,
  canChangeSchool,
  profileFieldKeysFor,
  supportsSchool,
} from '../../../types/profile'
import type {
  MyProfile,
  ProfileFieldKey,
  ProfileUpdatePayload,
  SchoolOption,
  SchoolVerificationStatus,
} from '../../../types/profile'

/** 组件形态：embedded=嵌入首页的卡片（默认）；page=ProfilePage.vue 整页（多展示概览头部）。 */
const props = withDefaults(defineProps<{
  variant?: 'embedded' | 'page'
}>(), {
  variant: 'embedded',
})

/** 档案加载中（EP-003）。 */
const loading = ref(false)
/** 保存中（EP-004，按钮 loading 并防重复提交）。 */
const saving = ref(false)
/** 加载失败文案（EP-003 错误）。 */
const loadError = ref('')
/** 保存失败文案（EP-004 错误，显示在表单底部）。 */
const saveError = ref('')
/** 是否处于“版本冲突”提示态：为 true 时模板展示黄色 warning alert 提示刷新后重新编辑。 */
const conflictNotice = ref(false)
/** 最近一次成功保存后服务端返回的新版本号；非 null 且无错误时显示“最近一次修改已保存”。 */
const savedVersion = ref<number | null>(null)
/** 当前登录用户的档案数据（EP-003 返回的 MyProfile），null 表示尚未加载成功。 */
const profile = ref<MyProfile | null>(null)
/** el-form 实例（用于 validate/clearValidate）。 */
const formRef = ref<FormInstance>()

/** 表单只承载当前角色可见的字段，未出现的字段不会进入请求体 */
const form = reactive<Record<ProfileFieldKey, string>>({ ...PROFILE_EMPTY_FORM })

/** 是否整页布局（variant === 'page'），决定模板展示整页概览头部还是紧凑卡片标题。 */
const isPageLayout = computed(() => props.variant === 'page')

/** 当前角色可编辑的字段列表（由 EP-003 返回的 user_type 决定，未加载成功时为空数组）。 */
const fieldKeys = computed<ProfileFieldKey[]>(() =>
  profile.value ? profileFieldKeysFor(profile.value.user_type) : [],
)

/** 头像首字母：优先真实姓名，其次用户名，最后回退“用”。 */
const profileInitial = computed(() => (
  profile.value?.real_name
  || profile.value?.username
  || '用'
).trim().slice(0, 1))

/** 角色对应的档案标题（学生档案/教师档案/评审专家档案/管理员档案，未知回退“个人档案”）。 */
const roleLabel = computed(() =>
  profile.value ? PROFILE_ROLE_LABELS[profile.value.user_type] ?? '个人档案' : '个人档案',
)

/** 学校归属（学生/教师才维护），选项来自组织与范围任务的 EP-085 学校主档 */
const schoolOptions = ref<SchoolOption[]>([])
/** EP-085 学校选项加载中（el-select loading）。 */
const schoolLoading = ref(false)
/** 学校选项是否至少成功加载过一次（避免每次 loadProfile 都重复请求 EP-085）。 */
const schoolOptionsLoaded = ref(false)
/** 学校下拉当前选中的学校 ID（初始回显 EP-003 的 school_id；改校时用于和库内值比较）。 */
const selectedSchoolId = ref('')

/** 当前角色是否维护学校归属（学生/教师为 true，管理员/评委为 false，模板隐藏学校区块）。 */
const schoolSupported = computed(() =>
  profile.value ? supportsSchool(profile.value.user_type) : false,
)

/** 是否允许本人在页面上改学校：未选校(null/空)或审核未通过(REJECTED)才可编辑，PENDING/VERIFIED 不可改。 */
const schoolEditable = computed(() =>
  profile.value ? canChangeSchool(profile.value.school_verification_status) : false,
)

/** 学校归属审核状态对应的展示元数据（标签文案/颜色/说明），无状态时为 null。 */
const schoolStatusMeta = computed(() => {
  const status = profile.value?.school_verification_status
  if (!status) {
    return null
  }
  return SCHOOL_STATUS_META[status as SchoolVerificationStatus] ?? null
})

/** 与服务端长度规则、必填规则保持一致，避免前端放过、后端报 400 */
const buildRules = (): FormRules => {
  const rules: FormRules = {}
  for (const key of fieldKeys.value) {
    const definition = PROFILE_FIELD_DEFINITIONS[key]
    const fieldRules: FormItemRule[] = [
      {
        required: definition.required,
        message: `请输入${definition.label}`,
        trigger: 'blur',
      },
      {
        max: definition.maxLength,
        message: `${definition.label}长度不能超过 ${definition.maxLength} 个字符`,
        trigger: 'blur',
      },
    ]
    if (key === 'student_no') {
      fieldRules.push({
        pattern: /^\S+$/,
        message: '学号不能包含空格',
        trigger: 'blur',
      })
    }
    rules[key] = fieldRules
  }
  return rules
}

/** 动态表单校验规则（随 fieldKeys 变化重算）：每个可见字段必填 + 最大长度；学号额外限制不能含空格。 */
const rules = computed<FormRules>(buildRules)

/**
 * 把 EP-003 返回的档案数据回填到表单。
 * 实现：先把 6 个档案字段都按“字符串则保留、否则空串”写入 form；
 * 再把当前角色不可见的字段清空（例如学生没有 title），保证 buildPayload 不会带上角色边界外的字段。
 */
const applyProfileToForm = (data: MyProfile): void => {
  for (const key of Object.keys(PROFILE_EMPTY_FORM) as ProfileFieldKey[]) {
    const value = data[key]
    form[key] = typeof value === 'string' ? value : ''
  }
  // 清空不可见字段，防止切换角色后残留学生/教师字段被提交
  const visible = profileFieldKeysFor(data.user_type)
  for (const key of Object.keys(PROFILE_EMPTY_FORM) as ProfileFieldKey[]) {
    if (!visible.includes(key)) {
      form[key] = ''
    }
  }
}

/**
 * 学校下拉：默认加载一页，支持按名称远程搜索。
 * 学校主档查询失败不能阻塞档案编辑，只提示不弹错。
 * 实现：调用 EP-085 GET /api/v1/schools（keyword 作为远程搜索词），结果写入 schoolOptions 并标记已加载；
 *      任何异常都被吞掉（将选项清空），不影响档案本身的查看与保存。
 */
const loadSchoolOptions = async (keyword = ''): Promise<void> => {
  schoolLoading.value = true
  try {
    const page = await fetchSchools({ keyword })
    schoolOptions.value = page.items
    schoolOptionsLoaded.value = true
  } catch {
    schoolOptions.value = []
  } finally {
    schoolLoading.value = false
  }
}

/** el-select 远程搜索回调：把用户输入的关键字交给 loadSchoolOptions 重新请求 EP-085。 */
const handleSchoolSearch = (keyword: string): void => {
  void loadSchoolOptions(keyword)
}

/**
 * 加载/刷新本人档案（调用 EP-003 GET /api/v1/users/me）。
 * 实现：loading=true → await fetchMyProfile() → 写入 profile 并 applyProfileToForm 回填表单 →
 * selectedSchoolId 回显 school_id（无则空串）→ 清除旧校验状态 →
 * 若角色维护学校且学校选项尚未加载，异步加载 EP-085；失败时用 profileErrorMessage 写入 loadError。
 */
const loadProfile = async (): Promise<void> => {
  loading.value = true
  loadError.value = ''
  try {
    const data = await fetchMyProfile()
    profile.value = data
    applyProfileToForm(data)
    selectedSchoolId.value = data.school_id ?? ''
    formRef.value?.clearValidate()
    if (supportsSchool(data.user_type) && !schoolOptionsLoaded.value) {
      void loadSchoolOptions()
    }
  } catch (error) {
    loadError.value = profileErrorMessage(error, '档案加载失败')
  } finally {
    loading.value = false
  }
}

/**
 * 只提交发生变化的字段，未改动字段保持库内原值。
 * 实现：payload 固定带 version（来自 EP-003 的 profile.version，供服务端乐观锁校验）；
 * 遍历当前角色可见字段，trim 后与原值不同才写入 payload[key]；
 * 再判断是否需要提交 school_id（学校字段可编辑且选择值与库内不同）；
 * 没有任何变化返回 null（调用方据此提示“没有需要保存的修改”且不发请求）。
 */
const buildPayload = (): ProfileUpdatePayload | null => {
  if (!profile.value) {
    return null
  }
  const payload: ProfileUpdatePayload = { version: profile.value.version }
  let changed = false
  for (const key of fieldKeys.value) {
    const current = form[key].trim()
    const origin = (profile.value[key] ?? '') as string
    if (current !== origin) {
      payload[key] = current
      changed = true
    }
  }
  // 选校/改校：只有当前角色维护学校、且选项与库内不同才提交 school_id
  if (
    schoolSupported.value
    && schoolEditable.value
    && selectedSchoolId.value
    && selectedSchoolId.value !== (profile.value.school_id ?? '')
  ) {
    payload.school_id = selectedSchoolId.value
    changed = true
  }
  return changed ? payload : null
}

/**
 * 保存档案（调用 EP-004 PATCH /api/v1/users/me）。
 * 实现：① 表单校验（@Size 口径的前端镜像，不通过直接返回）→ ② buildPayload 计算增量补丁，无变化则提示并返回 →
 * ③ saving=true → updateMyProfile(payload, createProfileIdempotencyKey())，请求头带 Idempotency-Key、请求体带 version →
 * ④ 成功：重新 loadProfile() 拉取服务端最新档案与版本，关闭冲突提示并记录 savedVersion，提示“资料已保存” →
 * ⑤ 失败：按业务码精确分支（见下）；finally 复位 saving。
 */
const handleSave = async (): Promise<void> => {
  if (!profile.value || !formRef.value) {
    return
  }
  saveError.value = ''
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) {
    return
  }
  const payload = buildPayload()
  if (!payload) {
    ElMessage.info(PROFILE_MESSAGES.emptyPatch)
    return
  }

  saving.value = true
  try {
    const result = await updateMyProfile(payload, createProfileIdempotencyKey())
    // 保存成功后重新拉取档案与版本，确保卡片显示的就是服务端结果
    await loadProfile()
    conflictNotice.value = false
    savedVersion.value = result.version
    ElMessage.success(PROFILE_MESSAGES.saved)
  } catch (error) {
    // 学号重复与版本冲突都是 HTTP 409，必须先按业务码区分，否则会把“学号已存在”误报成版本冲突
    if (isDuplicateStudentNo(error)) {
      // 业务码 20002：同校学号已存在 → 提示使用本人唯一学号
      conflictNotice.value = false
      saveError.value = PROFILE_MESSAGES.duplicateStudentNo
      ElMessage.error(saveError.value)
    } else if (isSchoolConflict(error)) {
      // 学校归属冲突与版本冲突共用 20001，必须展示服务端的具体原因
      conflictNotice.value = false
      saveError.value = profileErrorMessage(error)
      ElMessage.error(saveError.value)
    } else if (isProfileConflict(error)) {
      // 版本冲突：不静默覆盖，提示刷新后重试
      conflictNotice.value = true
      saveError.value = PROFILE_MESSAGES.conflict
      ElMessage.error(PROFILE_MESSAGES.conflict)
    } else if (isUnknownConflict(error)) {
      // 未知 409：既不是版本冲突也不是学号重复，明确提示而不是冒充版本冲突
      conflictNotice.value = false
      saveError.value = PROFILE_MESSAGES.unknownConflict
      ElMessage.error(saveError.value)
    } else {
      // 其他错误（400 参数校验 / 403 / 404 / 5xx 等）：走统一文案转换
      saveError.value = profileErrorMessage(error)
      ElMessage.error(saveError.value)
    }
  } finally {
    saving.value = false
  }
}

/** “刷新档案”按钮：清除冲突与错误提示，重新调用 EP-003 拉取最新档案并提示“已刷新为最新资料”。 */
const handleReload = async (): Promise<void> => {
  conflictNotice.value = false
  saveError.value = ''
    await loadProfile()
  ElMessage.success('已刷新为最新资料')
}

/** 挂载即加载本人档案（EP-003）。 */
onMounted(() => {
  void loadProfile()
})
</script>

<template>
  <article
    class="summary-card profile-editor-card"
    :class="{ 'profile-editor-card--page': isPageLayout }"
  >
    <header v-if="isPageLayout" class="profile-overview">
      <div class="profile-avatar" aria-hidden="true">{{ profileInitial }}</div>
      <div class="profile-overview__main">
        <div class="identity-name">
          <h2>{{ profile?.real_name || profile?.username || '个人资料' }}</h2>
          <el-tag
            v-if="profile"
            class="profile-role-tag"
            type="success"
            effect="plain"
            size="small"
          >
            {{ roleLabel }}
          </el-tag>
        </div>

        <dl v-if="profile" class="profile-meta">
          <div>
            <dt>登录账号</dt>
            <dd>{{ profile.username }}</dd>
          </div>
          <div v-if="schoolSupported">
            <dt>学校归属</dt>
            <dd>{{ profile.school_name || '未选择学校' }}</dd>
          </div>
        </dl>
      </div>
    </header>

    <div class="profile-editor-card__content">
      <div class="card-heading">
        <div>
          <p v-if="!isPageLayout" class="card-label">个人档案</p>
          <h2 v-if="isPageLayout" class="editor-heading">基础资料</h2>
        </div>
        <span v-if="!isPageLayout" class="heading-meta">
          <el-tag v-if="profile" type="success" effect="plain" size="small">{{ roleLabel }}</el-tag>
          <span class="version-pill">资料已同步</span>
        </span>
      </div>

      <el-alert
        v-if="loadError"
        class="profile-alert"
        type="error"
        :title="loadError"
        show-icon
        :closable="false"
      />

      <el-alert
        v-if="conflictNotice"
        class="profile-alert"
        type="warning"
        :title="PROFILE_MESSAGES.conflict"
        show-icon
        :closable="false"
      >
        <template #default>
          <span>资料已在其他页面更新，本次修改未写入。请刷新后重新编辑。</span>
        </template>
      </el-alert>

      <el-skeleton v-if="loading && !profile" :rows="4" animated />

      <template v-else-if="profile">
        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          class="profile-form"
          @submit.prevent
        >
          <el-form-item
            v-for="key in fieldKeys"
            :key="key"
            :label="PROFILE_FIELD_DEFINITIONS[key].label"
            :prop="key"
          >
            <el-input
              v-model="form[key]"
              :maxlength="PROFILE_FIELD_DEFINITIONS[key].maxLength"
              :placeholder="PROFILE_FIELD_DEFINITIONS[key].placeholder"
              clearable
            />
          </el-form-item>
        </el-form>

        <div v-if="schoolSupported" class="school-block">
          <p class="card-label">学校归属</p>
          <div class="school-state">
            <span class="school-name">{{ profile.school_name || '未选择学校' }}</span>
            <el-tag
              v-if="schoolStatusMeta"
              :type="schoolStatusMeta.tagType"
              effect="plain"
              size="small"
            >
              {{ schoolStatusMeta.label }}
            </el-tag>
            <span v-else class="school-plain">尚未提交审核</span>
          </div>
          <p v-if="profile.school_verification_status === 'REJECTED' && profile.school_review_reason" class="school-reason">
            驳回原因：{{ profile.school_review_reason }}
          </p>

          <el-select
            v-if="schoolEditable"
            v-model="selectedSchoolId"
            class="school-select"
            filterable
            remote
            reserve-keyword
            :remote-method="handleSchoolSearch"
            :loading="schoolLoading"
            placeholder="输入学校名称搜索并选择"
          >
            <el-option
              v-for="school in schoolOptions"
              :key="school.id"
              :label="schoolOptionLabel(school)"
              :value="school.id"
            />
          </el-select>

          <p class="field-hint">
            {{ schoolEditable
              ? '选择或更换学校后将提交管理员审核，审核通过前不能再次更换。'
              : (schoolStatusMeta ? schoolStatusMeta.description : '') }}
          </p>
        </div>

        <div v-if="profile.skill_tags.length > 0" class="readonly-block">
          <p class="card-label">技能标签（只读）</p>
          <div class="tag-list">
            <el-tag v-for="tag in profile.skill_tags" :key="tag" type="info" effect="plain">
              {{ tag }}
            </el-tag>
          </div>
        </div>

        <div class="footer">
          <div class="footer-actions">
            <el-button plain :loading="loading" @click="handleReload">刷新档案</el-button>
            <el-button type="primary" :loading="saving" @click="handleSave">
              保存档案
            </el-button>
          </div>
        </div>

        <p v-if="savedVersion !== null && !saveError" class="save-result">
          最近一次修改已保存
        </p>
        <p v-if="saveError" class="save-error">{{ saveError }}</p>
      </template>
    </div>
  </article>
</template>

<style scoped>
/* 作为首页 dashboard-grid 的直接子元素时整行占满，不需要改首页样式 */
.profile-editor-card {
  grid-column: 1 / -1;
  min-height: 0;
  padding: 24px;
  border: 1px solid rgba(23, 63, 53, 0.1);
  border-radius: 15px 15px 15px 4px;
  background: rgba(255, 255, 255, 0.82);
  box-shadow: 0 14px 36px rgba(22, 52, 44, 0.045);
  color: #18332c;
}

.profile-editor-card--page {
  padding: 0;
  overflow: hidden;
}

.profile-editor-card--page .profile-editor-card__content {
  min-width: 0;
  padding: 26px 32px 30px;
}

.profile-overview {
  display: flex;
  align-items: center;
  gap: 18px;
  padding: 22px 32px;
  color: #f0f5f1;
  background:
    radial-gradient(circle at 90% 10%, rgb(216 186 112 / 0.34), transparent 16rem),
    linear-gradient(135deg, #143b31, #275b4b);
}

.profile-avatar {
  display: grid;
  width: 60px;
  height: 60px;
  flex: 0 0 auto;
  place-items: center;
  border: 1px solid rgb(255 255 255 / 0.22);
  border-radius: 18px 18px 18px 5px;
  color: #17352e;
  background: linear-gradient(145deg, #ecd79e, #d8ba70);
  font-family: Georgia, "Songti SC", serif;
  font-size: 25px;
  font-weight: 700;
  box-shadow:
    inset 0 1px 0 rgb(255 255 255 / 0.42),
    0 10px 24px rgb(8 29 24 / 0.18);
}

.profile-overview__main {
  min-width: 0;
  flex: 1 1 auto;
}

.identity-name {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}

.identity-name h2 {
  margin: 0;
  color: #f0f5f1;
  font-size: 19px;
  font-weight: 600;
  line-height: 1.3;
}

.profile-role-tag {
  --el-tag-bg-color: rgb(255 255 255 / 0.1);
  --el-tag-border-color: rgb(255 255 255 / 0.26);
  --el-tag-text-color: #f0f5f1;
}

.profile-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 24px;
  margin: 7px 0 0;
}

.profile-meta div {
  display: flex;
  min-width: 0;
  align-items: baseline;
  gap: 7px;
}

.profile-meta dt {
  color: rgb(240 245 241 / 0.62);
  font-size: 11px;
}

.profile-meta dd {
  margin: 0;
  overflow-wrap: anywhere;
  color: #f0f5f1;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
}

.editor-heading {
  margin: 0;
  color: #18332c;
  font-size: 20px;
  font-weight: 600;
}

.card-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.card-label {
  margin: 0;
  color: #7f8c87;
  font-size: 10px;
  font-weight: 700;
  letter-spacing: 0.16em;
  text-transform: uppercase;
}

.heading-meta {
  display: flex;
  align-items: center;
  gap: 10px;
}

.version-pill {
  color: #345b50;
  font-family: "SFMono-Regular", Consolas, monospace;
  font-size: 11px;
}

.profile-alert {
  margin-top: 14px;
}

.profile-form {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px 20px;
  margin-top: 18px;
}

.profile-form :deep(.el-form-item) {
  margin-bottom: 10px;
}

.field-hint {
  margin: 2px 0 0;
  color: #94a09b;
  font-size: 11px;
  line-height: 1.5;
}

.readonly-block {
  margin-top: 6px;
  padding-top: 14px;
  border-top: 1px dashed rgba(23, 63, 53, 0.12);
}

.school-block {
  margin-top: 8px;
  padding-top: 14px;
  border-top: 1px dashed rgba(23, 63, 53, 0.12);
}

.school-state {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-top: 10px;
}

.school-name {
  color: #24443b;
  font-size: 14px;
  font-weight: 600;
}

.school-plain {
  color: #8b9692;
  font-size: 12px;
}

.school-reason {
  margin: 8px 0 0;
  color: #c45656;
  font-size: 12px;
}

.school-select {
  width: 100%;
  margin-top: 10px;
}

.tag-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}

.footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 18px;
  padding-top: 16px;
  border-top: 1px solid rgba(23, 63, 53, 0.1);
}

.footer-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.footer-actions :deep(.el-button) {
  min-height: 44px;
}

.save-result {
  margin: 10px 0 0;
  color: #3d8a70;
  font-size: 12px;
}

.save-error {
  margin: 10px 0 0;
  color: #c45656;
  font-size: 12px;
}

@media (max-width: 760px) {
  .profile-form {
    grid-template-columns: 1fr;
  }

  .profile-overview {
    align-items: flex-start;
    padding: 20px 24px;
  }

  .profile-editor-card--page .profile-editor-card__content {
    padding: 24px;
  }

  .profile-avatar {
    width: 54px;
    height: 54px;
    font-size: 22px;
  }

  .profile-meta {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 8px 16px;
    margin-top: 10px;
  }

  .profile-meta div {
    align-items: flex-start;
    flex-direction: column;
    gap: 2px;
  }
}
</style>
