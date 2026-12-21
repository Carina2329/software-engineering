import type {
  SubmittedWorkMaterialMode,
  SubmittedWorkMaterialType,
} from '../../types/work'

export const WORK_MATERIAL_COPY = {
  uploadFile: '上传文件',
  addFile: '继续添加文件',
  downloadAttachment: '下载附件',
  removeFile: '移除文件',
  noMaterialsInVersion: '当前版本没有可查看的材料',
  noStudentMaterials: '当前没有需要提交的材料',
  noFile: '该材料尚未上传文件',
  noUrl: '未填写链接',
  savedToDraft: '文件已保存到当前草稿',
  removedFromMaterial: '文件已移除',
  saveHint: '请按要求上传文件或填写链接，完成后保存草稿。',
  requiredFileHint: '正式提交前需上传文件。',
  requiredUrlHint: '正式提交前需填写链接。',
} as const

export function workMaterialModeLabel(mode: SubmittedWorkMaterialMode): string {
  if (mode === 'REQUIRED') return '必填'
  if (mode === 'OPTIONAL') return '选填'
  return '已关闭'
}

export function workMaterialTypeLabel(type: SubmittedWorkMaterialType): string {
  return type === 'FILE' ? '文件' : '链接'
}
