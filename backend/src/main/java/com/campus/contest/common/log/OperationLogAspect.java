package com.campus.contest.common.log;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;

/**
 * 操作日志 AOP 切面。
 *
 * <p>切面只负责“围绕业务方法收集调用事实”，不参与业务事务。采集步骤固定为：</p>
 * <ol>
 *   <li>记录纳秒级开始时间，保证耗时不受系统时钟回拨影响；</li>
 *   <li>执行目标 Controller 方法并保留其返回值或原始异常；</li>
 *   <li>在 {@code finally} 中把方法签名、参数、结果、异常和耗时交给
 *       {@link OperationLogRecorder} 统一记录；</li>
 *   <li>捕获日志链路自身抛出的任何异常，只写 WARN，绝不覆盖业务结果或原始异常。</li>
 * </ol>
 *
 * <p>注意：日志采集在业务方法返回后发生，因此 AOP 数据库写入不属于业务事务，也不能用于
 * 保证业务数据与审计记录原子提交。需要同事务审计的关键写操作仍由业务 Service 调用
 * {@code AuditLogService} 完成。</p>
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class OperationLogAspect {

    private final OperationLogRecorder recorder;

    /**
     * 环绕被 {@link OperationLog} 标记的方法。
     *
     * <p>这里故意不在 catch 中吞掉业务异常，而是先保存原异常，再在 finally 记录后原样抛出；
     * 这样既可以让上层异常处理器生成正确的 HTTP 状态和业务码，也可以让审计记录拿到真实失败原因。
     * 如果日志记录失败，catch 块会把影响严格限制在日志链路内。</p>
     */
    @Around("@annotation(operationLog)")
    public Object around(ProceedingJoinPoint joinPoint, OperationLog operationLog) throws Throwable {
        long started = System.nanoTime();
        Object result = null;
        Throwable original = null;
        try {
            result = joinPoint.proceed();
            return result;
        } catch (Throwable throwable) {
            original = throwable;
            throw throwable;
        } finally {
            try {
                // 使用反射签名获取参数名，便于脱敏器按 name 字段识别 password、token 等敏感参数。
                // 代理方法拿不到签名时退回 null，脱敏器会使用 arg0/arg1 并继续按值类型做过滤。
                Signature signature = joinPoint.getSignature();
                String methodName = signature == null ? null : signature.getName();
                String[] parameterNames = signature instanceof MethodSignature methodSignature
                        ? methodSignature.getParameterNames()
                        : null;
                recorder.record(new OperationLogRecorder.Invocation(
                        operationLog.module(),
                        operationLog.operation(),
                        operationLog.persistDb(),
                        operationLog.logParams(),
                        methodName,
                        parameterNames,
                        joinPoint.getArgs(),
                        result,
                        original,
                        System.nanoTime() - started
                ));
            } catch (Throwable logFailure) {
                // 日志是旁路能力：日志器、序列化器或数据库异常都不能影响业务返回和原始异常。
                log.warn("AOP 操作日志采集失败，不影响业务返回", logFailure);
            }
        }
    }
}
