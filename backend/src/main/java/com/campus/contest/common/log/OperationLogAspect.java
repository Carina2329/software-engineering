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
 * 操作日志切面。日志采集的任何异常都不能影响业务返回或原始异常。
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class OperationLogAspect {

    private final OperationLogRecorder recorder;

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
                log.warn("AOP 操作日志采集失败，不影响业务返回", logFailure);
            }
        }
    }
}
