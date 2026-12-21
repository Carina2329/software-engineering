package com.campus.contest.common.log;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 操作日志采集注解。
 *
 * <p>该注解只标记 Controller 入口，不直接决定日志保存在哪里。运行时由
 * {@link OperationLogAspect} 读取注解配置，在目标方法执行结束后统一采集：
 * 操作模块、操作名称、方法名、执行结果、耗时、请求 URI、客户端 IP 和脱敏后的参数。</p>
 *
 * <p>设计上把“记录文件日志”和“写入数据库审计表”拆开：</p>
 * <ul>
 *   <li>文件日志由 {@code OPERATION_LOG} 日志器异步写入 operation.log，适合运行排查；</li>
 *   <li>数据库日志通过 {@code persistDb=true} 复用 {@code sys_oper_log}，供管理员在
 *       EP-010 / EP-122 查询；</li>
 *   <li>关键业务已经与自身事务绑定写入审计时必须保持 {@code persistDb=false}，
 *       否则同一个请求会在事务提交后再写一条重复记录。</li>
 * </ul>
 *
 * <p>该注解只允许作用于方法。参数和返回值中可能包含密码、令牌、邮箱、文件内容等敏感信息，
 * 因此实际记录前必须经过 {@link LogSanitizer} 统一脱敏。</p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OperationLog {

    /**
     * 操作所属模块，与操作日志查询页的模块筛选和 {@code sys_oper_log.module} 保持一致。
     * 例如：AUTH、CONTEST、TEAM、WORK、FILE、REVIEW。
     */
    String module();

    /**
     * 稳定的操作编码，建议使用大写蛇形命名，例如 {@code UPLOAD_INIT}。
     * 该值用于筛选和审计追踪，不使用会随页面文案变化的中文句子。
     */
    String operation();

    /**
     * 是否由 AOP 在文件日志之外额外写入 {@code sys_oper_log}。
     *
     * <p>AOP 是在目标方法返回后记录，因此这里的数据库写入属于 best-effort，失败只写 WARN，
     * 不能改变业务成功或原始异常。对“业务数据与审计必须同事务提交”的关键操作，应继续使用
     * {@code AuditLogService} 在业务 Service 的事务内记录，并保持本字段为 false。</p>
     */
    boolean persistDb() default false;

    /**
     * 是否允许采集调用参数。
     *
     * <p>默认允许，但是否真正写入仍由 {@link LogSanitizer} 的字段名黑名单、对象类型过滤和
     * 长度截断决定。对参数体积很大或确定没有排查价值的接口可以显式设为 false，
     * 但下游仍会保留安全响应 ID（如 upload_id、file_id）。</p>
     */
    boolean logParams() default true;
}
