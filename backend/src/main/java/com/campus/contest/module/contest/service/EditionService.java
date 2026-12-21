package com.campus.contest.module.contest.service;

import com.campus.contest.module.contest.dto.EditionCreateRequest;
import com.campus.contest.module.contest.dto.EditionPageQuery;
import com.campus.contest.module.contest.dto.EditionPublishRequest;
import com.campus.contest.module.contest.dto.EditionUpdateRequest;
import com.campus.contest.module.contest.vo.EditionCreateVO;
import com.campus.contest.module.contest.vo.EditionDetailVO;
import com.campus.contest.module.contest.vo.EditionPageVO;
import com.campus.contest.module.contest.vo.EditionPublishVO;
import com.campus.contest.module.contest.vo.EditionVersionVO;

/** 届次业务接口：列表、创建、详情、编辑和发布。 */
public interface EditionService {

    /** 查询某竞赛系列下当前用户可见的届次分页。 */
    EditionPageVO page(Long contestId, EditionPageQuery query);

    /** 在竞赛系列下创建届次，同时生成隐藏默认赛道并写入审计。 */
    EditionCreateVO create(Long contestId, EditionCreateRequest request, String idempotencyKey);

    /** 查询单个届次详情，返回动态开放/只读状态和学校名额。 */
    EditionDetailVO get(Long editionId);

    /** 按乐观锁版本修改届次及其学校名额。 */
    EditionVersionVO update(Long editionId, EditionUpdateRequest request, String idempotencyKey);

    /** 校验配置完整性后发布届次；发布属于状态迁移，必须携带幂等键。 */
    EditionPublishVO publish(Long editionId, EditionPublishRequest request, String idempotencyKey);
}
