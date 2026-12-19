/**
 * 当前公共契约的唯一全局基线。
 *
 * 历史阶段脚本只校验各自的领域契约；只有当前 business-core 校验读取这里的
 * OpenAPI 版本、接口总数和有效数据库表数量。阶段 7 完成旧表清理后为 31，
 * 加上 AI 助手 5 张表后当前为 36。
 */
export const CURRENT_CONTRACT_BASELINE = Object.freeze({
<<<<<<< HEAD
  openapiVersion: '1.12.0',
  endpointCount: 109,
  databaseTables: 36,
=======
  openapiVersion: '1.13.0',
  endpointCount: 107,
  databaseTables: 31,
>>>>>>> origin/develop
})
