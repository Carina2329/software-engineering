package com.campus.contest.module.system.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.system.dto.OperationLogPageQuery;
import com.campus.contest.module.system.service.OperationLogQueryService;
import com.campus.contest.module.system.vo.OperationLogDetailVO;
import com.campus.contest.module.system.vo.OperationLogPageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;

/**
 * 操作日志查询 HTTP 入口。
 *
 * <p>本控制器只提供只读查询能力：</p>
 * <ul>
 *   <li>EP-010：按操作人、模块、操作名、结果、traceId 和时间范围分页查询；</li>
 *   <li>EP-122：按日志 ID 读取单条详情并展示二次脱敏后的参数。</li>
 * </ul>
 *
 * <p>方法级 {@code @PreAuthorize} 负责垂直权限；服务层会再次确认当前用户必须是平台 GLOBAL
 * 管理员，防止只凭权限字符串查看全平台审计数据。请求体中的日期时间由 Spring 按 ISO-8601
 * 解析为 OffsetDateTime，再在服务层转换到上海业务时区进行半开区间查询。</p>
 */
@RestController
@RequestMapping("/api/v1/operation-logs")
@RequiredArgsConstructor
public class OperationLogController {

    private final OperationLogQueryService operationLogQueryService;

    /**
     * EP-010：分页查询操作日志。
     *
     * <p>Controller 只负责接收和组装查询条件，不在这一层做分页上限、时间跨度、排序白名单
     * 或结果码校验；这些规则集中在 Service 中，避免 HTTP 入口与内部调用出现两套口径。</p>
     */
    @GetMapping
    @PreAuthorize("hasAuthority('system:log:list')")
    public Result<OperationLogPageVO> list(
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size,
            @RequestParam(value = "sort", required = false) String sort,
            @RequestParam(value = "user_id", required = false) Long userId,
            @RequestParam(value = "module", required = false) String module,
            @RequestParam(value = "operation", required = false) String operation,
            @RequestParam(value = "result", required = false) String result,
            @RequestParam(value = "trace_id", required = false) String traceId,
            @RequestParam(value = "created_from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime createdFrom,
            @RequestParam(value = "created_to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime createdTo
    ) {
        OperationLogPageQuery query = new OperationLogPageQuery();
        query.setPage(page);
        query.setSize(size);
        query.setSort(sort);
        query.setUserId(userId);
        query.setModule(module);
        query.setOperation(operation);
        query.setResult(result);
        query.setTraceId(traceId);
        query.setCreatedFrom(createdFrom);
        query.setCreatedTo(createdTo);
        return Result.ok(operationLogQueryService.page(query));
    }

    /**
     * EP-122：按主键查询日志详情。
     *
     * <p>服务层会在读取后再次调用 {@link com.campus.contest.common.log.LogSanitizer}
     * 对 params 脱敏，避免历史记录或异常写入数据在展示端泄露敏感字段。</p>
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('system:log:list')")
    public Result<OperationLogDetailVO> detail(@PathVariable("id") Long id) {
        return Result.ok(operationLogQueryService.detail(id));
    }
}
