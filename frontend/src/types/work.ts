import type { ContestTrackTopicMode, WorkMaterialMode } from './contest'

export type WorkSubmissionStatus = 'DRAFT' | 'SUBMITTED' | 'WITHDRAWN'
export type WorkFileType = 'MAIN_DOCUMENT' | 'CODE_ARCHIVE'

export interface WorkFileItem {
  file_id: string
  file_type: WorkFileType
  file_name: string
  mime_type: string | null
  size: number
}

export interface WorkSubmissionItem {
  id: string
  team_id: string
  registration_id: string
  version_no: number
  status: WorkSubmissionStatus
  work_title: string | null
  track_name: string | null
  content_summary: string | null
  submit_time: string | null
  updated_at: string | null
}

export interface WorkSubmissionPage {
  items: WorkSubmissionItem[]
  total: number
  page: number
  size: number
  has_more: boolean
}

export interface WorkSubmissionDetail {
  id: string
  team_id: string
  edition_id: string
  registration_id: string
  version_no: number
  status: WorkSubmissionStatus
  work_title: string | null
  summary: string | null
  track_id_snapshot: string | null
  track_name_snapshot: string | null
  topic_mode_snapshot: ContestTrackTopicMode
  single_topic_title_snapshot: string | null
  single_topic_description_snapshot: string | null
  topic_id: string | null
  topic_code_snapshot: string | null
  topic_name_snapshot: string | null
  topic_description_snapshot: string | null
  project_name: string | null
  project_direction: string | null
  project_description: string | null
  tech_keywords: string | null
  innovation_summary: string | null
  demo_video_url: string | null
  git_repo_url: string | null
  files: WorkFileItem[]
  submit_time: string | null
  lock_time: string | null
  withdrawn_at: string | null
  version: number
  can_edit: boolean
  can_submit: boolean
  can_withdraw: boolean
}

export interface WorkSubmissionContentRequest {
  work_title?: string | null
  summary?: string | null
  topic_id?: string | null
  project_name?: string | null
  project_direction?: string | null
  project_description?: string | null
  tech_keywords?: string | null
  innovation_summary?: string | null
  demo_video_url?: string | null
  git_repo_url?: string | null
}

export interface WorkSubmissionForm {
  work_title: string
  summary: string
  topic_id: string
  project_name: string
  project_direction: string
  project_description: string
  tech_keywords: string
  innovation_summary: string
  demo_video_url: string
  git_repo_url: string
}

export interface WorkSubmissionUpdateRequest extends WorkSubmissionContentRequest {
  version: number
}

export interface WorkSubmissionVersionResult {
  id: string
  status: WorkSubmissionStatus
  version: number
  version_no: number
}

export interface StudentWorkPolicy {
  edition_id: string
  main_material_mode?: WorkMaterialMode
  main_material_name?: string
  main_material_extensions?: string
  main_material_max_mb?: number
  code_archive_mode?: WorkMaterialMode
  code_archive_extensions?: string
  code_archive_max_mb?: number
  demo_video_mode?: WorkMaterialMode
  demo_video_max_length?: number
  git_repo_mode?: WorkMaterialMode
  git_repo_max_length?: number
  version: number
  config_frozen: boolean
}

export interface WorkSubmissionCreateRequest extends WorkSubmissionContentRequest {
}

export interface WorkSubmissionPageQuery {
  page?: number
  size?: number
  status?: WorkSubmissionStatus
  keyword?: string
  team_id?: string
}

export interface WorkFileSetRequest {
  file_id: string
  version: number
}

export interface BatchUploadResult {
  file_name: string
  file_id: string | null
  size: number
  path: string | null
  success: boolean
  duplicated: boolean
  error: string | null
}

export interface BatchUploadResponse {
  results: BatchUploadResult[]
  success_count: number
  failure_count: number
}

export interface UploadInitResponse {
  upload_id: string
  total_chunks: number
  chunk_size: number
  already_exists: boolean
  file_id: string | null
}

export interface UploadChunkResponse {
  upload_id: string
  chunk_index: number
  uploaded_chunks: number
  missing_chunks: number[]
}

export interface UploadMergeResponse {
  upload_id: string
  file_id: string
  status: string
}

export const WORK_SUBMISSION_STATUS_LABELS: Record<WorkSubmissionStatus, string> = {
  DRAFT: '草稿',
  SUBMITTED: '已提交',
  WITHDRAWN: '已撤回',
}

export const WORK_SUBMISSION_STATUS_TONES: Record<
  WorkSubmissionStatus,
  'info' | 'success' | 'warning'
> = {
  DRAFT: 'info',
  SUBMITTED: 'success',
  WITHDRAWN: 'warning',
}

export const WORK_MATERIAL_LABELS: Record<WorkFileType, string> = {
  MAIN_DOCUMENT: '主作品文件',
  CODE_ARCHIVE: '代码 / 作品压缩包',
}
