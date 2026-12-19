/**
 * 当前公共契约的唯一全局基线。
 *
 * 历史阶段脚本只校验各自的领域契约；只有当前 business-core 校验读取这里的
 * OpenAPI 版本、接口总数和有效数据库表数量。阶段 7 完成旧表清理后，
 * databaseTables 为 31；2026-12-19 删除 4 张未使用的占位表后，它们原本不计入
 * 有效表口径，因此 databaseTables 保持 31。
 */
export const CURRENT_CONTRACT_BASELINE = Object.freeze({
  openapiVersion: '1.14.0',
  endpointCount: 103,
  databaseTables: 31,
})
