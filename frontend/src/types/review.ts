export type WorkMaterialType = 'FILE' | 'URL'

export type WorkMaterialMode = 'DISABLED' | 'OPTIONAL' | 'REQUIRED'

export type WorkMaterialVisibility = 'BLIND_REVIEW' | 'ADMIN_ONLY'

export interface EditionWorkMaterial {
  id: string
  material_name: string
  material_type: WorkMaterialType
  material_mode: WorkMaterialMode
  visibility: WorkMaterialVisibility
  sort_no: number
  allowed_extensions: string | null
  max_file_size_bytes: number | null
  max_length: number | null
}

export interface EditionWorkPolicyConfig {
  edition_id: string
  material_version: number
  material_frozen_at: string | null
  rubric_version: number
  rubric_frozen_at: string | null
  materials: EditionWorkMaterial[]
}

export interface WorkMaterialSaveItem {
  material_name: string
  material_type: WorkMaterialType
  material_mode: WorkMaterialMode
  visibility: WorkMaterialVisibility
  sort_no: number
  allowed_extensions?: string
  max_file_size_bytes?: number
  max_length?: number
}

export interface WorkMaterialSaveRequest {
  material_version: number
  materials: WorkMaterialSaveItem[]
}

export interface ReviewRubric {
  id: string
  dimension_name: string
  weight: string
  score_range: '0-100'
  description: string | null
  sort_no: number
  version: number
}

export interface ReviewRubricPage {
  rubric_version: number
  rubric_frozen_at: string | null
  items: ReviewRubric[]
}

export interface ReviewRubricCreateRequest {
  dimension_name: string
  weight: string
  description?: string | null
  sort_no: number
}

export interface ReviewRubricUpdateRequest extends Partial<ReviewRubricCreateRequest> {
  version: number
}

export interface ReviewRubricMutationResult {
  id: string
  version: number
  rubric_version: number
}

export interface ReviewRubricDeleteResult {
  id: string
  deleted: boolean
  rubric_version: number
}

export type ReviewAssignmentStatus =
  | 'PENDING'
  | 'IN_PROGRESS'
  | 'SUBMITTED'
  | 'CANCELLED'

export interface ReviewAssignmentItem {
  id: string
  submission_id: string
  reviewer_id: string
  status: ReviewAssignmentStatus
  total_score: string | null
  submitted_at: string | null
  version: number
  contest_name: string | null
  edition_name: string | null
  work_title: string | null
  completed_dimensions: number
  total_dimensions: number
  review_start: string | null
  publish_start: string | null
}

export interface ReviewAssignmentPage {
  items: ReviewAssignmentItem[]
  total: number
  page: number
  size: number
  has_more: boolean
}

export interface ReviewAssignmentQuery {
  edition_id?: string
  reviewer_id?: string
  status?: ReviewAssignmentStatus
  page?: number
  size?: number
  sort?: string
}

export interface AvailableReviewer {
  reviewer_id: string
  reviewer_name: string
}

export interface AvailableReviewerPage {
  items: AvailableReviewer[]
}

export interface ReviewAssignmentCreateItem {
  submission_id: string
  reviewer_ids: string[]
}

export interface ReviewAssignmentCreateRequest {
  edition_id: string
  items: ReviewAssignmentCreateItem[]
}

export interface ReviewAssignmentCreateResult {
  assignment_ids: string[]
  created_count: number
}

export interface ReviewAssignmentCancelRequest {
  version: number
  cancel_reason: string
}

export interface ReviewAssignmentCancelResult {
  assignment_id: string
  status: 'CANCELLED'
  version: number
}

export interface ReviewScoreItem {
  rubric_id: string
  score: string
  comment: string | null
}

export interface ReviewScoreDraftItem {
  rubric_id: string
  score: number
  comment?: string | null
}

export interface ReviewScoreSaveRequest {
  scores: ReviewScoreDraftItem[]
  comment?: string | null
  version: number
}

export interface ReviewScoreSaveResult {
  assignment_id: string
  total_score: string
  status: 'IN_PROGRESS'
  version: number
}

export interface ReviewSubmitRequest {
  version: number
}

export interface ReviewSubmitResult {
  assignment_id: string
  status: 'SUBMITTED'
}

export interface BlindReviewFile {
  file_id: string
  mime_type: string | null
  file_size: number
  sort_no: number
}

export interface BlindReviewMaterial {
  submission_material_id: string
  material_name: string
  material_type: WorkMaterialType
  sort_no: number
  url_value: string | null
  files: BlindReviewFile[]
}

export interface BlindSubmissionDetail {
  assignment_id: string
  status: 'PENDING' | 'IN_PROGRESS' | 'SUBMITTED'
  submission_id: string
  version_no: number
  work_title: string | null
  summary: string | null
  track_name_snapshot: string | null
  topic_mode_snapshot: string | null
  single_topic_title_snapshot: string | null
  single_topic_description_snapshot: string | null
  topic_name_snapshot: string | null
  topic_description_snapshot: string | null
  project_name: string | null
  project_direction: string | null
  project_description: string | null
  tech_keywords: string | null
  innovation_summary: string | null
  materials: BlindReviewMaterial[]
  dimensions: ReviewRubric[]
  scores: ReviewScoreItem[]
  total_score: string | null
  comment: string | null
  version: number
  contest_name: string | null
  edition_name: string | null
  review_start: string | null
  publish_start: string | null
  can_score: boolean
  read_only: boolean
}

export interface ReviewAssignmentResult {
  assignment_id: string
  reviewer_id: string
  status: 'SUBMITTED'
  total_score: string
  scores: ReviewScoreItem[]
}

export interface ReviewSubmissionProgress {
  submission_id: string
  work_title: string | null
  effective_assignment_count: number
  submitted_count: number
  cancelled_count: number
  results_released: boolean
  average_score: string | null
  assignment_results: ReviewAssignmentResult[] | null
}

export interface ReviewProgressPage {
  items: ReviewSubmissionProgress[]
  total: number
  page: number
  size: number
  has_more: boolean
}

export interface ReviewProgressQuery {
  submission_id?: string
  page?: number
  size?: number
}

export interface ReviewRankingItem {
  rank_no: number
  submission_id: string
  school_name: string
  team_name: string
  member_names: string[]
  average_score: string
}

export interface ReviewRankingData {
  items: ReviewRankingItem[]
  completed_count: number
  export_count: number
}

export const REVIEW_ASSIGNMENT_STATUS_LABELS: Record<ReviewAssignmentStatus, string> = {
  PENDING: '待处理',
  IN_PROGRESS: '评分中',
  SUBMITTED: '已确认',
  CANCELLED: '已取消',
}

export const REVIEW_ASSIGNMENT_STATUS_TONES: Record<
  ReviewAssignmentStatus,
  'info' | 'warning' | 'success' | 'danger'
> = {
  PENDING: 'info',
  IN_PROGRESS: 'warning',
  SUBMITTED: 'success',
  CANCELLED: 'danger',
}

export const WORK_MATERIAL_TYPE_OPTIONS: Array<{
  value: WorkMaterialType
  label: string
  description: string
}> = [
  { value: 'FILE', label: '文件', description: '学生上传一个或多个文件' },
  { value: 'URL', label: '链接', description: '学生填写 HTTP/HTTPS 链接' },
]

export const WORK_MATERIAL_MODE_OPTIONS: Array<{
  value: WorkMaterialMode
  label: string
}> = [
  { value: 'DISABLED', label: '关闭' },
  { value: 'OPTIONAL', label: '选填' },
  { value: 'REQUIRED', label: '必填' },
]

export const WORK_MATERIAL_VISIBILITY_OPTIONS: Array<{
  value: WorkMaterialVisibility
  label: string
  description: string
}> = [
  {
    value: 'BLIND_REVIEW',
    label: '盲评可见',
    description: '匿名评委和指导教师可以查看该材料',
  },
  {
    value: 'ADMIN_ONLY',
    label: '仅管理员',
    description: '评委和教师不可见，仅队长和管理员可以查看',
  },
]
