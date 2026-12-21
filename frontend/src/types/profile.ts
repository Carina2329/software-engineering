/**
 * 个人档案前端类型定义（BIZ-PROFILE-001）。
 * 字段以 docs/api/openapi-v1.json 的 EP-003 / EP-004 为唯一事实源：
 * 学生：real_name、student_no、college、major、grade；
 * 教师：real_name、college、title；
 * version 只用于乐观锁，不是业务资料字段。
 */

export type ProfileUserType = 'STUDENT' | 'TEACHER' | 'REVIEWER' | 'ADMIN' | ''

/** EP-003 当前用户响应中本任务关心的档案字段 */
export interface MyProfile {
  id: string
  username: string
  real_name: string
  user_type: string
  college?: string | null
  major?: string | null
  grade?: string | null
  student_no?: string | null
  title?: string | null
  /** 学校主档 ID，未选校时为 null（EP-004 用字符串提交） */
  school_id?: string | null
  school_name?: string | null
  province_code?: string | null
  /** 学校归属是否已审核通过 */
  school_verified?: boolean
  /** PENDING / VERIFIED / REJECTED，未选校时为 null */
  school_verification_status?: string | null
  school_review_reason?: string | null
  version: number
  /** 旧数据只读兼容，不提供编辑入口 */
  skill_tags: string[]
  roles: string[]
  data_scopes: string[]
  permissions: string[]
}

/** 个人档案允许出现的全部字段名 */
export type ProfileFieldKey =
  | 'real_name'
  | 'student_no'
  | 'college'
  | 'major'
  | 'grade'
  | 'title'

/** EP-004 请求体：未提交的字段保持库内原值 */
export interface ProfileUpdatePayload {
  real_name?: string
  student_no?: string
  college?: string
  major?: string
  grade?: string
  title?: string
  /** 选校/改校时提交；服务端调 SchoolAffiliationService 校验并置为待审核 */
  school_id?: string
  version: number
}

/** EP-004 响应体 */
export interface ProfileUpdateResult {
  id: string
  version: number
}

/** 表单字段元数据：key 字段名、label 中文标签、maxLength 最大长度、required 是否必填、placeholder 输入提示。 */
export interface ProfileFieldDefinition {
  key: ProfileFieldKey
  label: string
  maxLength: number
  required: boolean
  placeholder: string
}

/** 与服务端 ProfileServiceImpl 的长度和必填规则保持一致 */
export const PROFILE_FIELD_DEFINITIONS: Record<ProfileFieldKey, ProfileFieldDefinition> = {
  real_name: {
    key: 'real_name',
    label: '姓名',
    maxLength: 32,
    required: true,
    placeholder: '请输入真实姓名',
  },
  student_no: {
    key: 'student_no',
    label: '学号',
    maxLength: 20,
    required: true,
    placeholder: '请输入本人学号',
  },
  college: {
    key: 'college',
    label: '学院',
    maxLength: 64,
    required: true,
    placeholder: '请输入所在学院',
  },
  major: {
    key: 'major',
    label: '专业',
    maxLength: 64,
    required: true,
    placeholder: '请输入所学专业',
  },
  grade: {
    key: 'grade',
    label: '年级',
    maxLength: 8,
    required: true,
    placeholder: '如 2024',
  },
  title: {
    key: 'title',
    label: '职称',
    maxLength: 32,
    required: true,
    placeholder: '如 副教授',
  },
}

/** 学生可编辑字段集合（与后端 ProfileServiceImpl 的学生字段边界一致）。 */
const STUDENT_FIELD_KEYS: ProfileFieldKey[] = ['real_name', 'student_no', 'college', 'major', 'grade']
/** 教师可编辑字段集合（不含学生专属的学号/专业/年级）。 */
const TEACHER_FIELD_KEYS: ProfileFieldKey[] = ['real_name', 'college', 'title']
/** 管理员/评委等其他角色可编辑的通用字段集合。 */
const COMMON_FIELD_KEYS: ProfileFieldKey[] = ['real_name', 'college']

/** 表单初始值：所有档案字段置空串（ProfileEditorCard.vue 用它初始化 reactive 表单）。 */
export const PROFILE_EMPTY_FORM: Record<ProfileFieldKey, string> = {
  real_name: '',
  student_no: '',
  college: '',
  major: '',
  grade: '',
  title: '',
}

/** 当前角色可编辑的字段；教师不能看到学生字段，学生不能看到职称 */
export function profileFieldKeysFor(userType: string): ProfileFieldKey[] {
  if (userType === 'STUDENT') {
    return [...STUDENT_FIELD_KEYS]
  }
  if (userType === 'TEACHER') {
    return [...TEACHER_FIELD_KEYS]
  }
  return [...COMMON_FIELD_KEYS]
}

/** 页面提示文案常量：版本冲突、学号重复、未知 409、无改动、保存成功。 */
export const PROFILE_MESSAGES = {
  conflict: '资料已被修改，请刷新后重试',
  duplicateStudentNo: '学号已存在，请使用本人唯一学号',
  unknownConflict: '保存时遇到资料冲突，请刷新后重试',
  emptyPatch: '没有需要保存的修改',
  saved: '资料已保存',
} as const

/** EP-085 返回的可选学校（学校主档由组织与范围权限任务维护） */
export interface SchoolOption {
  id: string
  school_code: string
  school_name: string
  province_code: string
  province_name: string
}

/** 学校归属审核状态：与后端 SchoolAffiliationState.status 对齐 */
export type SchoolVerificationStatus = 'PENDING' | 'VERIFIED' | 'REJECTED'

interface SchoolStatusMeta {
  label: string
  tagType: 'success' | 'warning' | 'danger' | 'info'
  description: string
}

export const SCHOOL_STATUS_META: Record<SchoolVerificationStatus, SchoolStatusMeta> = {
  PENDING: {
    label: '待审核',
    tagType: 'warning',
    description: '学校归属已提交，等待管理员审核；审核期间不能再次更换学校。',
  },
  VERIFIED: {
    label: '已通过',
    tagType: 'success',
    description: '学校归属已审核通过，不能由本人直接更换；如确需变更请联系管理员。',
  },
  REJECTED: {
    label: '未通过',
    tagType: 'danger',
    description: '学校归属审核未通过，可按驳回原因重新选择学校并再次提交。',
  },
}

/**
 * 是否允许本人在页面上更改学校。
 * 依据公共校验语义：已通过（VERIFIED）与待审核（PENDING）都不能由本人直接切换，
 * 只有未选校或审核未通过（REJECTED）可以重新选择。
 */
export function canChangeSchool(status?: string | null): boolean {
  if (!status) {
    return true
  }
  return status === 'REJECTED'
}

/** 学校归属是否属于当前角色可维护的档案范围 */
export function supportsSchool(userType: string): boolean {
  return userType === 'STUDENT' || userType === 'TEACHER'
}

/** 各角色档案页标题（EP-003 user_type → 中文标题，未知角色回退“个人档案”）。 */
export const PROFILE_ROLE_LABELS: Record<string, string> = {
  STUDENT: '学生档案',
  TEACHER: '教师档案',
  REVIEWER: '评审专家档案',
  ADMIN: '管理员档案',
}
