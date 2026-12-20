package com.campus.contest.module.system.service;

import com.campus.contest.module.system.dto.AuditLogCommand;

/**
 * 登录、授权和关键写操作的统一审计写入入口。
 *
 * <p>调用方必须把业务上下文转换成 {@link AuditLogCommand} 再调用 {@link #record}。
 * 本接口不负责生成事件，也不捕获异常：在关键业务中，它与业务修改处于同一个数据库事务，
 * 审计写入失败必须触发业务回滚；在认证失败或 AOP 旁路审计中，由调用方按 best-effort 策略
 * 捕获异常，避免日志系统反过来阻断正常流程。</p>
 */
public interface AuditLogService {

    /**
     * 写入一条审计日志。
     *
     * <p>实现类会再次对 params 做脱敏，并补齐缺失的 traceId、创建时间、创建人和版本字段。</p>
     */
    void record(AuditLogCommand command);
}
