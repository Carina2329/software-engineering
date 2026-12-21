package com.campus.contest.module.work.service;

import com.campus.contest.module.work.dto.WorkFileSetRequest;
import com.campus.contest.module.work.dto.WorkSubmissionCreateRequest;
import com.campus.contest.module.work.dto.WorkSubmissionPageQuery;
import com.campus.contest.module.work.dto.WorkSubmissionUpdateRequest;
import com.campus.contest.module.work.vo.WorkSubmissionDetailVO;
import com.campus.contest.module.work.vo.WorkSubmissionPageVO;
import com.campus.contest.module.work.vo.WorkSubmissionVersionVO;
import com.campus.contest.module.work.vo.WorkMaterialFilesVO;

public interface WorkSubmissionService {

    WorkSubmissionPageVO list(
            Long editionId,
            WorkSubmissionPageQuery query
    );

    WorkSubmissionVersionVO create(
            Long teamId,
            WorkSubmissionCreateRequest request,
            String idempotencyKey
    );

    WorkSubmissionDetailVO detail(Long submissionId);

    WorkSubmissionVersionVO update(
            Long submissionId,
            WorkSubmissionUpdateRequest request,
            String idempotencyKey
    );

    WorkSubmissionVersionVO submit(
            Long submissionId,
            Integer version,
            String idempotencyKey
    );

    WorkSubmissionVersionVO withdraw(
            Long submissionId,
            Integer version,
            String idempotencyKey
    );

    WorkMaterialFilesVO setFiles(
            Long submissionId,
            Long submissionMaterialId,
            WorkFileSetRequest request,
            String idempotencyKey
    );

    WorkMaterialFilesVO removeFile(
            Long submissionId,
            Long submissionMaterialId,
            Long fileId,
            Integer version,
            String idempotencyKey
    );
}
