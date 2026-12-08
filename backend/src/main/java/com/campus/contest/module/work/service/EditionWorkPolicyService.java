package com.campus.contest.module.work.service;

import com.campus.contest.module.work.dto.EditionWorkPolicyUpdateRequest;
import com.campus.contest.module.work.vo.EditionWorkPolicyVO;

public interface EditionWorkPolicyService {

    EditionWorkPolicyVO getStudentPolicy(Long editionId);

    EditionWorkPolicyVO getManagePolicy(Long editionId);

    EditionWorkPolicyVO update(
            Long editionId,
            EditionWorkPolicyUpdateRequest request,
            String idempotencyKey
    );
}
