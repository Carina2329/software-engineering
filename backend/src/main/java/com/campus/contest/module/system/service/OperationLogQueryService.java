package com.campus.contest.module.system.service;

import com.campus.contest.module.system.dto.OperationLogPageQuery;
import com.campus.contest.module.system.vo.OperationLogDetailVO;
import com.campus.contest.module.system.vo.OperationLogPageVO;

/**
 * 操作日志只读查询服务。
 *
 * <p>该服务面向平台全局管理员，负责 EP-010 分页查询和 EP-122 详情读取。
 * 实现层统一处理权限范围、分页参数、排序白名单、时间范围、结果码格式及输出前脱敏，
 * Controller 不应绕过本接口直接访问 Mapper。</p>
 */
public interface OperationLogQueryService {

    /**
     * 按条件分页查询操作日志。
     *
     * <p>默认时间范围为最近 30 天，最多查询 90 天；返回结果按时间倒序并追加 id 倒序，
     * 确保同一时刻写入的记录也拥有稳定顺序。非平台 GLOBAL 管理员将收到数据范围错误。</p>
     */
    OperationLogPageVO page(OperationLogPageQuery query);

    /**
     * 查询单条日志详情。
     *
     * <p>详情中的自由文本参数在返回前必须再次脱敏，任何日志不存在或无权查看的情况都使用
     * 统一资源不存在语义。</p>
     */
    OperationLogDetailVO detail(Long id);
}
