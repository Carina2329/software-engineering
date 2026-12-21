package com.campus.contest.module.team.service;

import com.campus.contest.module.team.dto.EntryGrantBatchRequest;
import com.campus.contest.module.team.vo.EntryGrantBatchVO;
import com.campus.contest.module.team.vo.EntryGrantListVO;

/**
 * 届次资格名单服务接口：提供批量 UPSERT/REVOKE 和按状态查询资格名单。
 */
public interface EditionEntryGrantService {

    EntryGrantBatchVO batch(
            Long editionId,
            EntryGrantBatchRequest request,
            String idempotencyKey
    );

    EntryGrantListVO list(Long editionId, String status);
}
