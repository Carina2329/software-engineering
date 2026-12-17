import type { ContestTrackTopicMode, WorkMaterialMode } from './contest'

export type WorkSubmissionStatus = 'DRAFT' | 'SUBMITTED' | 'WITHDRAWN'
export type SubmittedWorkMaterialType = 'FILE' | 'URL'
export type SubmittedWorkMaterialMode = WorkMaterialMode
export type SubmittedWorkMaterialVisibility = 'BLIND_REVIEW' | 'ADMIN_ONLY'

export interface SubmittedWorkMaterialFile {
  file_id: string
  file_name: string
  mime_type: string | null
  file_size: number
}

export interface SubmittedWorkMaterial {
  submission_material_id: string
  material_name: string
  material_type: SubmittedWorkMaterialType
  material_mode: SubmittedWorkMaterialMode
  visibility: SubmittedWorkMaterialVisibility
  sort_no: number
  url_value: string | null
  files: SubmittedWorkMaterialFile[]
}

export interface EditionWorkMaterialDefinition {
  id: string
  material_name: string
  material_type: SubmittedWorkMaterialType
  material_mode: SubmittedWorkMaterialMode
  visibility: SubmittedWorkMaterialVisibility
  sort_no: number
  allowed_extensions: string | null
  max_file_size_bytes: number | null
  max_length: number | null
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
  materials: SubmittedWorkMaterial[]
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
  material_urls: Record<string, string>
}

export interface WorkMaterialUrlUpdate {
  submission_material_id: string
  url_value: string | null
}

export interface WorkSubmissionUpdateRequest extends WorkSubmissionContentRequest {
  version: number
  material_urls?: WorkMaterialUrlUpdate[]
}

export interface WorkSubmissionVersionResult {
  id: string
  status: WorkSubmissionStatus
  version: number
  version_no: number
}

export interface StudentWorkPolicy {
  edition_id: string
  material_version: number
  material_frozen_at: string | null
  rubric_version: number
  rubric_frozen_at: string | null
  materials: EditionWorkMaterialDefinition[]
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
  file_ids: string[]
  version: number
}

export interface WorkMaterialFilesResponse {
  id: string
  submission_material_id: string
  file_ids: string[]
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
  upload_id: string | null
  total_chunks: number
  chunk_size: number
  already_exists: boolean
  file_id: string | null
}

export interface UploadInitRequest {
  file_name: string
  total_size: number
  sha256: string
  chunk_size: number
}

export interface UploadChunkResponse {
  upload_id: string
  chunk_index: number
  uploaded_chunks: number
  missing_chunks: number[]
}

export type UploadTaskStatus = 'UPLOADING' | 'MERGING' | 'COMPLETED' | 'FAILED'

export interface UploadProgressResponse {
  id: string
  status: UploadTaskStatus
  total_chunks: number
  uploaded_chunks: number
  missing_chunks: number[]
  expire_at: string | null
}

export interface UploadMergeResponse {
  upload_id: string
  file_id: string | null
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
