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
    description: '匿名评委可以查看该材料',
  },
  {
    value: 'ADMIN_ONLY',
    label: '仅管理员',
    description: '评委不可见，仅管理员可访问',
  },
]
