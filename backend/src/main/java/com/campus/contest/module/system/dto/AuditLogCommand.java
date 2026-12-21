package com.campus.contest.module.system.dto;

/**
 * 审计日志写入命令。
 *
 * <p>字段与审计写入流程一一对应。params 允许传结构化 JSON 字符串，服务层会再次脱敏；
 * 不要把已经截取的文件内容、单个密码或完整令牌交给调用方，只能传必要的业务标识。</p>
 *
 * @param userId 操作者 ID；匿名操作可为 null
 * @param module 业务模块码，例如 AUTH、TEAM、WORK
 * @param operation 稳定操作码，例如 TEAM_APPROVE
 * @param requestUri 不含查询参数的请求路径
 * @param requestMethod HTTP 方法
 * @param params 待脱敏后的结构化 JSON，或 null
 * @param ip 客户端 IP；后台任务可为 null
 * @param durationMs 处理耗时毫秒
 * @param result 0 成功，否则为业务错误码
 * @param traceId 请求追踪号；为空时由 AuditLogServiceImpl 从当前 MDC 补齐
 */
public record AuditLogCommand(
        Long userId,
        String module,
        String operation,
        String requestUri,
        String requestMethod,
        String params,
        String ip,
        Integer durationMs,
        Integer result,
        String traceId
) {
}
