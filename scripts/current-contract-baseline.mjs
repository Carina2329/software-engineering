/**
 * 当前公共契约的唯一全局基线。
 *
 * 历史阶段脚本只校验各自的领域契约；只有当前 business-core 校验读取这里的
 * OpenAPI 版本、接口总数和有效数据库表数量。阶段 7 完成旧表清理后为 31；
 * 2026-12-19 删除 4 张未使用的占位表（原本不计入有效表口径，仍为 31），
 * 并移除 4 个未实现接口（107→103）；AI 规则与报名助手新增 4 个接口和
 * 5 张表后，当前为 107 个接口、36 张有效表。
 */
export const CURRENT_CONTRACT_BASELINE = Object.freeze({
  openapiVersion: '1.15.0',
  endpointCount: 107,
  databaseTables: 36,
})
