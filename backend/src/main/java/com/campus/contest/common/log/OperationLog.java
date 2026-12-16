package com.campus.contest.common.log;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记需要由 AOP 采集操作日志的 Controller 方法。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OperationLog {

    String module();

    String operation();

    /**
     * 是否由 AOP 补充写入 sys_oper_log。
     * 已有事务内审计的接口保持 false，避免重复记录。
     */
    boolean persistDb() default false;

    boolean logParams() default true;
}
