package com.campus.contest.common;

import com.campus.contest.common.trace.TraceContext;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/**
 * 全项目统一响应包装。
 *
 * <p>Controller 必须返回本类型，不能直接把实体或裸字符串交给 Jackson 序列化。
 * 对外结构固定为 {@code code/message/data/trace_id}：</p>
 * <ul>
 *   <li>{@code code=0} 表示成功，非 0 表示业务或系统错误；</li>
 *   <li>{@code message} 是面向用户的结果说明；</li>
 *   <li>{@code data} 保存真正的业务数据或校验详情；</li>
 *   <li>{@code trace_id} 从当前请求的 {@link TraceContext} 读取，用于把前端反馈与服务端日志关联。</li>
 * </ul>
 */
@Data
public class Result<T> {

    /** 业务结果码；0 成功，非 0 失败。HTTP 状态由 Controller 注解或全局异常处理器映射。 */
    private Integer code;

    /** 可展示给调用方的结果文案，不应包含令牌、密码、堆栈或内部异常类名。 */
    private String message;

    /** 实际业务数据。错误场景可为 null，也可承载字段校验详情或可重试分片序号。 */
    private T data;

    /** 当前请求的追踪号，与响应头 X-Trace-Id 和服务器日志中的 traceId 相同。 */
    @JsonProperty("trace_id")
    private String traceId;

    /** 构造成功响应，并从当前请求上下文中自动填充 trace_id。 */
    public static <T> Result<T> ok(T data) {
        Result<T> r = new Result<>();
        r.code = 0;
        r.message = "success";
        r.data = data;
        r.traceId = TraceContext.currentTraceId();
        return r;
    }

    /** 构造无数据的成功响应。 */
    public static <T> Result<T> ok() {
        return ok(null);
    }

    /**
     * 构造失败响应。
     *
     * <p>这里只填充业务码和文案，不自行决定 HTTP 状态；全局异常处理器会结合
     * {@link ErrorCode} 统一输出对应 HTTP 状态。</p>
     */
    public static <T> Result<T> fail(Integer code, String message) {
        Result<T> r = new Result<>();
        r.code = code;
        r.message = message;
        r.traceId = TraceContext.currentTraceId();
        return r;
    }

    /** 使用错误码定义中的标准数字码和默认文案构造失败响应。 */
    public static <T> Result<T> fail(ErrorCode errorCode) {
        return fail(errorCode.getCode(), errorCode.getMessage());
    }

    /** 在标准错误码基础上附加结构化详情，例如冲突原因或需要重传的分片编号。 */
    public static <T> Result<T> fail(ErrorCode errorCode, T data) {
        Result<T> result = fail(errorCode);
        result.setData(data);
        return result;
    }
}
