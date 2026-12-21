package com.campus.contest.module.contest.service;

import com.campus.contest.module.contest.dto.MilestoneCreateRequest;
import com.campus.contest.module.contest.dto.MilestoneUpdateRequest;
import com.campus.contest.module.contest.vo.MilestoneCreateVO;
import com.campus.contest.module.contest.vo.MilestoneVO;
import com.campus.contest.module.contest.vo.MilestoneVersionVO;

import java.util.List;

/** 赛程节点业务接口。 */
public interface MilestoneService {

    /** 查询指定届次下启用的赛程节点。 */
    List<MilestoneVO> list(Long editionId);

    /** 在指定届次新增赛程节点；要求幂等键，并在同一事务中写审计。 */
    MilestoneCreateVO create(Long editionId, MilestoneCreateRequest request, String idempotencyKey);

    /** 按版本号编辑赛程节点；发布后的时间边界由实现校验。 */
    MilestoneVersionVO update(Long milestoneId, MilestoneUpdateRequest request, String idempotencyKey);
}
