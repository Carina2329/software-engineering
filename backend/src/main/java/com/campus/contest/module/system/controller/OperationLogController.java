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
 * EP-010 操作日志分页查询、EP-122 操作日志详情。
 */
@RestController
@RequestMapping("/api/v1/operation-logs")
@RequiredArgsConstructor
public class OperationLogController {

    private final OperationLogQueryService operationLogQueryService;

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

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('system:log:list')")
    public Result<OperationLogDetailVO> detail(@PathVariable("id") Long id) {
        return Result.ok(operationLogQueryService.detail(id));
    }
}
