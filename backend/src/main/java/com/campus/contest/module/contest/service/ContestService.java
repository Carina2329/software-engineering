package com.campus.contest.module.contest.service;

import com.campus.contest.module.contest.dto.ContestCreateRequest;
import com.campus.contest.module.contest.dto.ContestPageQuery;
import com.campus.contest.module.contest.dto.ContestUpdateRequest;
import com.campus.contest.module.contest.vo.ContestCreateVO;
import com.campus.contest.module.contest.vo.ContestDetailVO;
import com.campus.contest.module.contest.vo.ContestPageVO;
import com.campus.contest.module.contest.vo.ContestVersionVO;

/** 竞赛系列业务接口：分页、详情、创建和编辑。实现负责授权、校验、幂等、事务和审计。 */
public interface ContestService {

    /** 分页查询当前用户可见的竞赛系列。 */
    ContestPageVO page(ContestPageQuery query);

    /** 查询竞赛系列详情；不可见与不存在统一按无资源结果处理。 */
    ContestDetailVO get(Long contestId);

    /** 幂等创建竞赛系列，Idempotency-Key 必须由调用方提供。 */
    ContestCreateVO create(ContestCreateRequest request, String idempotencyKey);

    /** 按版本号编辑竞赛系列；幂等键可选。 */
    ContestVersionVO update(Long contestId, ContestUpdateRequest request, String idempotencyKey);
}
