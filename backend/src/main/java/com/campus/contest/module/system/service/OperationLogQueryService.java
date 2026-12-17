package com.campus.contest.module.system.service;

import com.campus.contest.module.system.dto.OperationLogPageQuery;
import com.campus.contest.module.system.vo.OperationLogDetailVO;
import com.campus.contest.module.system.vo.OperationLogPageVO;

/**
 * 操作日志查询服务。
 */
public interface OperationLogQueryService {

    OperationLogPageVO page(OperationLogPageQuery query);

    OperationLogDetailVO detail(Long id);
}
