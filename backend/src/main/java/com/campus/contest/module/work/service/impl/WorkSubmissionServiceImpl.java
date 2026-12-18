package com.campus.contest.module.work.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.entity.ContestTopicDO;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import com.campus.contest.module.contest.enums.EditionStatus;
import com.campus.contest.module.contest.enums.TrackTopicMode;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.mapper.ContestTopicMapper;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.system.dto.AuthorizationSnapshot;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.module.team.entity.TeamDO;
import com.campus.contest.module.team.entity.TeamRegistrationDO;
import com.campus.contest.module.team.enums.TeamStatus;
import com.campus.contest.module.team.mapper.TeamMapper;
import com.campus.contest.module.team.mapper.TeamRegistrationMapper;
import com.campus.contest.module.team.service.TeamAuthorizationService;
import com.campus.contest.module.team.service.TeamReadScope;
import com.campus.contest.module.work.dto.WorkFileSetRequest;
import com.campus.contest.module.work.dto.WorkMaterialUrlUpdateRequest;
import com.campus.contest.module.work.dto.WorkSubmissionCreateRequest;
import com.campus.contest.module.work.dto.WorkSubmissionPageQuery;
import com.campus.contest.module.work.dto.WorkSubmissionUpdateRequest;
import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import com.campus.contest.module.work.entity.EditionWorkMaterialDO;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.entity.UploadTaskDO;
import com.campus.contest.module.work.entity.WorkContentLockDO;
import com.campus.contest.module.work.entity.WorkFileDO;
import com.campus.contest.module.work.entity.WorkSubmissionDO;
import com.campus.contest.module.work.entity.WorkSubmissionMaterialDO;
import com.campus.contest.module.work.enums.WorkMaterialMode;
import com.campus.contest.module.work.enums.WorkSubmissionStatus;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.EditionWorkMaterialMapper;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.UploadTaskMapper;
import com.campus.contest.module.work.mapper.WorkContentLockMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMaterialMapper;
import com.campus.contest.module.work.service.WorkAuditService;
import com.campus.contest.module.work.service.WorkSubmissionService;
import com.campus.contest.module.work.vo.WorkFileVO;
import com.campus.contest.module.work.vo.WorkSubmissionDetailVO;
import com.campus.contest.module.work.vo.WorkSubmissionItemVO;
import com.campus.contest.module.work.vo.WorkSubmissionPageVO;
import com.campus.contest.module.work.vo.WorkSubmissionMaterialVO;
import com.campus.contest.module.work.vo.WorkSubmissionVersionVO;
import com.campus.contest.module.work.vo.WorkMaterialFilesVO;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class WorkSubmissionServiceImpl implements WorkSubmissionService {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final ZoneOffset BUSINESS_OFFSET = ZoneOffset.ofHours(8);
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int UPLOAD_COMPLETED = 3;
    private static final int MAX_MATERIALS = 20;
    private static final int MAX_FILES_PER_MATERIAL = 20;
    private static final int MAX_FILES_PER_SUBMISSION = 100;
    private static final long MAX_FILE_BYTES = 5L * 1024L * 1024L * 1024L;
    private static final long MAX_SUBMISSION_BYTES = 20L * 1024L * 1024L * 1024L;
    private static final int MAX_URL_LENGTH = 1000;
    private static final Set<String> ADMIN_ROLES = Set.of(
            "ADMIN",
            "SCHOOL_ADMIN",
            "PROVINCE_ADMIN",
            "NATIONAL_ADMIN",
            "EVENT_MANAGER"
    );
    private static final Set<String> TEACHER_ROLES = Set.of("TEACHER");

    private final WorkSubmissionMapper submissionMapper;
    private final WorkFileMapper workFileMapper;
    private final WorkContentLockMapper contentLockMapper;
    private final EditionWorkConfigMapper configMapper;
    private final EditionWorkMaterialMapper materialMapper;
    private final WorkSubmissionMaterialMapper submissionMaterialMapper;
    private final TeamMapper teamMapper;
    private final TeamRegistrationMapper registrationMapper;
    private final ContestEditionMapper editionMapper;
    private final ContestTrackMapper trackMapper;
    private final ContestTopicMapper topicMapper;
    private final FileMapper fileMapper;
    private final UploadTaskMapper uploadTaskMapper;
    private final TeamAuthorizationService teamAuthorizationService;
    private final ContestAuthorizationService contestAuthorizationService;
    private final AuthorizationSnapshotService authorizationSnapshotService;
    private final CurrentUserProvider currentUserProvider;
    private final IdempotencyService idempotencyService;
    private final WorkFileContentValidator fileContentValidator;
    private final WorkAuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Override
    public WorkSubmissionPageVO list(Long editionId, WorkSubmissionPageQuery query) {
        ContestEditionDO edition = teamAuthorizationService.requireEditionForList(editionId);
        Long userId = currentUserProvider.requireUserId();
        AuthorizationSnapshot snapshot = authorizationSnapshotService.loadRequired(userId);
        TeamReadScope scope = teamAuthorizationService.currentReadScope();
        WorkSubmissionStatus statusFilter = parseOptionalStatus(query == null ? null : query.getStatus());
        String keyword = query == null ? null : normalizeKeyword(query.getKeyword());
        Long teamIdFilter = parseOptionalId(
                query == null ? null : query.getTeamId(),
                "team_id"
        );
        int page = normalizePage(query == null ? null : query.getPage());
        int size = normalizeSize(query == null ? null : query.getSize());

        List<WorkSubmissionDO> rows = submissionMapper.selectByEdition(editionId);
        List<WorkSubmissionItemVO> filtered = new ArrayList<>();
        for (WorkSubmissionDO row : rows) {
            if (teamIdFilter != null && !Objects.equals(teamIdFilter, row.getTeamId())) {
                continue;
            }
            TeamDO team = teamMapper.selectById(row.getTeamId());
            if (team == null || !canRead(team, edition, row, userId, snapshot, scope)) {
                continue;
            }
            WorkSubmissionStatus status = WorkSubmissionStatus.fromDatabaseValue(row.getStatus());
            if (statusFilter != null && status != statusFilter) {
                continue;
            }
            if (keyword != null && !containsKeyword(team, row, keyword)) {
                continue;
            }
            filtered.add(new WorkSubmissionItemVO(
                    String.valueOf(row.getId()),
                    String.valueOf(row.getTeamId()),
                    String.valueOf(row.getRegistrationId()),
                    row.getVersionNo(),
                    status.name(),
                    row.getWorkTitle(),
                    row.getTrackNameSnapshot(),
                    contentSummary(row),
                    offset(row.getSubmitTime()),
                    offset(row.getUpdatedAt())
            ));
        }
        filtered.sort(Comparator.comparing(
                WorkSubmissionItemVO::updatedAt,
                Comparator.nullsLast(Comparator.reverseOrder())
        ));
        long total = filtered.size();
        int from = Math.min((page - 1) * size, filtered.size());
        int to = Math.min(from + size, filtered.size());
        return new WorkSubmissionPageVO(
                filtered.subList(from, to),
                total,
                page,
                size,
                to < filtered.size()
        );
    }

    @Override
    public WorkSubmissionVersionVO create(
            Long teamId,
            WorkSubmissionCreateRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalid("请求体不能为空");
        }
        requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = createFingerprint(teamId, request);
        return executeIdempotently(
                operatorId, "WORK_SUBMISSION_CREATE", idempotencyKey, fingerprint,
                WorkSubmissionVersionVO.class,
                () -> transactionTemplate.execute(status ->
                        doCreate(teamId, request, operatorId)
                )
        );
    }

    @Override
    public WorkSubmissionVersionVO update(
            Long submissionId,
            WorkSubmissionUpdateRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalid("请求体不能为空");
        }
        requireVersion(request.getVersion());
        requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = updateFingerprint(submissionId, request);
        return executeIdempotently(
                operatorId, "WORK_SUBMISSION_UPDATE", idempotencyKey, fingerprint,
                WorkSubmissionVersionVO.class,
                () -> transactionTemplate.execute(status ->
                        doUpdate(submissionId, request, operatorId)
                )
        );
    }

    @Override
    public WorkSubmissionVersionVO submit(
            Long submissionId,
            Integer version,
            String idempotencyKey
    ) {
        requireVersion(version);
        requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = Map.of(
                "submission_id", String.valueOf(submissionId),
                "version", version
        );
        return executeIdempotently(
                operatorId, "WORK_SUBMISSION_SUBMIT", idempotencyKey, fingerprint,
                WorkSubmissionVersionVO.class,
                () -> transactionTemplate.execute(status ->
                        doSubmit(submissionId, version, operatorId)
                )
        );
    }

    @Override
    public WorkSubmissionVersionVO withdraw(
            Long submissionId,
            Integer version,
            String idempotencyKey
    ) {
        requireVersion(version);
        requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = Map.of(
                "submission_id", String.valueOf(submissionId),
                "version", version
        );
        return executeIdempotently(
                operatorId, "WORK_SUBMISSION_WITHDRAW", idempotencyKey, fingerprint,
                WorkSubmissionVersionVO.class,
                () -> transactionTemplate.execute(status ->
                        doWithdraw(submissionId, version, operatorId)
                )
        );
    }

    @Override
    public WorkMaterialFilesVO setFiles(
            Long submissionId,
            Long submissionMaterialId,
            WorkFileSetRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalid("请求体不能为空");
        }
        requireVersion(request.getVersion());
        requireIdempotencyKey(idempotencyKey);
        requirePositiveId(submissionMaterialId, "submission_material_id");
        List<Long> fileIds = parseFileIds(request.getFileIds());
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("submission_id", String.valueOf(submissionId));
        fingerprint.put("submission_material_id", String.valueOf(submissionMaterialId));
        fingerprint.put("file_ids", fileIds);
        fingerprint.put("version", request.getVersion());
        return executeIdempotently(
                operatorId, "WORK_MATERIAL_FILES_SET", idempotencyKey, fingerprint,
                WorkMaterialFilesVO.class,
                () -> transactionTemplate.execute(status ->
                        doSetFiles(
                                submissionId,
                                submissionMaterialId,
                                fileIds,
                                request.getVersion(),
                                operatorId
                        )
                )
        );
    }

    @Override
    public WorkMaterialFilesVO removeFile(
            Long submissionId,
            Long submissionMaterialId,
            Long fileId,
            Integer version,
            String idempotencyKey
    ) {
        requireVersion(version);
        requireIdempotencyKey(idempotencyKey);
        requirePositiveId(submissionMaterialId, "submission_material_id");
        requirePositiveId(fileId, "file_id");
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = Map.of(
                "submission_id", String.valueOf(submissionId),
                "submission_material_id", String.valueOf(submissionMaterialId),
                "file_id", String.valueOf(fileId),
                "version", version
        );
        return executeIdempotently(
                operatorId, "WORK_MATERIAL_FILE_REMOVE", idempotencyKey, fingerprint,
                WorkMaterialFilesVO.class,
                () -> transactionTemplate.execute(status ->
                        doRemoveFile(
                                submissionId,
                                submissionMaterialId,
                                fileId,
                                version,
                                operatorId
                        )
                )
        );
    }

    @Override
    public WorkSubmissionDetailVO detail(Long submissionId) {
        WorkSubmissionDO submission = requireSubmission(submissionId);
        TeamDO team = requireTeam(submission.getTeamId());
        ContestEditionDO edition = requireEdition(submission.getEditionId());
        Long userId = currentUserProvider.requireUserId();
        AuthorizationSnapshot snapshot = authorizationSnapshotService.loadRequired(userId);
        TeamReadScope scope = teamAuthorizationService.currentReadScope();
        if (!canRead(team, edition, submission, userId, snapshot, scope)) {
            throw notFound("作品不存在或对当前用户不可见");
        }
        WorkSubmissionStatus status = WorkSubmissionStatus.fromDatabaseValue(submission.getStatus());
        boolean leader = Objects.equals(userId, team.getLeaderId());
        boolean administrator = snapshot.roleCodes() != null
                && snapshot.roleCodes().stream().anyMatch(ADMIN_ROLES::contains);
        boolean canEdit = leader
                && status == WorkSubmissionStatus.DRAFT
                && writable(team, edition, submission);
        boolean canSubmit = canEdit;
        boolean canWithdraw = leader
                && status == WorkSubmissionStatus.SUBMITTED
                && writable(team, edition, submission);
        List<WorkSubmissionMaterialVO> materials = listMaterialSnapshots(
                submission.getId(),
                !leader && !administrator
        );
        return detailResponse(
                submission, materials, canEdit, canSubmit, canWithdraw
        );
    }

    private WorkSubmissionVersionVO doCreate(
            Long teamId,
            WorkSubmissionCreateRequest request,
            Long operatorId
    ) {
        TeamDO initialTeam = requireTeam(teamId);
        if (initialTeam.getCurrentRegistrationId() == null) {
            throw conflict("队伍没有已审核通过的报名轮次");
        }
        TeamRegistrationDO registration = registrationMapper.selectActiveByIdForUpdate(
                initialTeam.getCurrentRegistrationId()
        );
        if (registration == null) {
            throw notFound("报名轮次不存在");
        }
        TeamDO team = requireTeam(teamId);
        teamAuthorizationService.requireLeader(team);
        if (!Objects.equals(team.getCurrentRegistrationId(), registration.getId())) {
            throw conflict("报名轮次已变化，请刷新后重试");
        }
        validateRegistrationForWrite(team, registration);
        ContestEditionDO edition = requireEdition(registration.getEditionId());
        requireSubmissionWindow(edition);
        WorkSubmissionDO draft = submissionMapper.selectByRegistrationAndStatusForUpdate(
                registration.getId(),
                WorkSubmissionStatus.DRAFT.databaseValue()
        );
        if (draft != null) {
            throw conflict("当前报名已存在作品草稿");
        }
        WorkSubmissionDO submitted = submissionMapper.selectByRegistrationAndStatusForUpdate(
                registration.getId(),
                WorkSubmissionStatus.SUBMITTED.databaseValue()
        );
        if (submitted != null) {
            throw conflict("当前报名已有正式提交，必须先撤回后才能创建新版本");
        }
        ContestTrackDO track = trackMapper.selectByIdForUpdate(registration.getTrackId());
        if (track == null) {
            throw notFound("赛道不存在");
        }

        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        PreparedMaterials materials = lockAndPrepareMaterials(
                edition.getId(), operatorId, now
        );
        WorkSubmissionDO entity = new WorkSubmissionDO();
        entity.setTeamId(teamId);
        entity.setEditionId(edition.getId());
        entity.setRegistrationId(registration.getId());
        entity.setVersionNo(submissionMapper.selectMaxVersionNo(registration.getId()) + 1);
        entity.setStatus(WorkSubmissionStatus.DRAFT.databaseValue());
        entity.setTrackIdSnapshot(track.getId());
        entity.setTrackNameSnapshot(registration.getTrackNameSnapshot() == null
                ? track.getTrackName()
                : registration.getTrackNameSnapshot());
        entity.setTopicModeSnapshot(track.getTopicMode());
        applyContent(
                entity,
                requestFields(request),
                track,
                null,
                now
        );
        entity.setCreatedAt(now);
        entity.setCreatedBy(operatorId);
        entity.setUpdatedAt(now);
        entity.setUpdatedBy(operatorId);
        entity.setDeleted(0);
        entity.setVersion(0);
        submissionMapper.insert(entity);
        insertMaterialSnapshots(entity.getId(), materials.materials(), operatorId, now);
        auditService.record(operatorId, "WORK_SUBMISSION_CREATE", Map.of(
                "team_id", String.valueOf(teamId),
                "registration_id", String.valueOf(registration.getId()),
                "submission_id", String.valueOf(entity.getId()),
                "version_no", entity.getVersionNo(),
                "material_version", materials.materialVersion()
        ));
        return versionResponse(entity, materials.materialVersion());
    }

    private WorkSubmissionVersionVO doUpdate(
            Long submissionId,
            WorkSubmissionUpdateRequest request,
            Long operatorId
    ) {
        WorkSubmissionDO snapshot = requireSubmission(submissionId);
        TeamRegistrationDO registration = registrationMapper.selectActiveByIdForUpdate(
                snapshot.getRegistrationId()
        );
        WorkSubmissionDO locked = submissionMapper.selectByIdForUpdate(submissionId);
        if (locked == null || registration == null) {
            throw notFound("作品或报名轮次不存在");
        }
        if (!Objects.equals(locked.getVersion(), request.getVersion())) {
            throw conflict("数据已被他人修改，请刷新后重试");
        }
        TeamDO team = requireTeam(locked.getTeamId());
        teamAuthorizationService.requireLeader(team);
        validateRegistrationForWrite(team, registration);
        if (!Objects.equals(team.getCurrentRegistrationId(), registration.getId())
                || !Objects.equals(locked.getRegistrationId(), registration.getId())) {
            throw conflict("报名轮次已变化，请刷新后重试");
        }
        requireDraft(locked);
        ContestEditionDO edition = requireEdition(locked.getEditionId());
        requireSubmissionWindow(edition);
        ContestTrackDO track = requireTrack(locked.getTrackIdSnapshot());
        WorkContentLockDO lock = contentLockMapper.selectByRegistrationForUpdate(
                registration.getId()
        );
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        applyContent(
                locked,
                requestFields(request),
                track,
                lock,
                now
        );
        int updated = submissionMapper.update(
                null,
                Wrappers.<WorkSubmissionDO>lambdaUpdate()
                        .eq(WorkSubmissionDO::getId, locked.getId())
                        .eq(WorkSubmissionDO::getVersion, request.getVersion())
                        .eq(WorkSubmissionDO::getStatus, WorkSubmissionStatus.DRAFT.databaseValue())
                        .set(WorkSubmissionDO::getWorkTitle, locked.getWorkTitle())
                        .set(WorkSubmissionDO::getSummary, locked.getSummary())
                        .set(WorkSubmissionDO::getTrackIdSnapshot, locked.getTrackIdSnapshot())
                        .set(WorkSubmissionDO::getTrackNameSnapshot, locked.getTrackNameSnapshot())
                        .set(WorkSubmissionDO::getTopicModeSnapshot, locked.getTopicModeSnapshot())
                        .set(WorkSubmissionDO::getSingleTopicTitleSnapshot,
                                locked.getSingleTopicTitleSnapshot())
                        .set(WorkSubmissionDO::getSingleTopicDescriptionSnapshot,
                                locked.getSingleTopicDescriptionSnapshot())
                        .set(WorkSubmissionDO::getTopicId, locked.getTopicId())
                        .set(WorkSubmissionDO::getTopicCodeSnapshot,
                                locked.getTopicCodeSnapshot())
                        .set(WorkSubmissionDO::getTopicNameSnapshot,
                                locked.getTopicNameSnapshot())
                        .set(WorkSubmissionDO::getTopicDescriptionSnapshot,
                                locked.getTopicDescriptionSnapshot())
                        .set(WorkSubmissionDO::getProjectName, locked.getProjectName())
                        .set(WorkSubmissionDO::getProjectDirection, locked.getProjectDirection())
                        .set(WorkSubmissionDO::getProjectDescription,
                                locked.getProjectDescription())
                        .set(WorkSubmissionDO::getTechKeywords, locked.getTechKeywords())
                        .set(WorkSubmissionDO::getInnovationSummary,
                                locked.getInnovationSummary())
                        .set(WorkSubmissionDO::getUpdatedAt, now)
                        .set(WorkSubmissionDO::getUpdatedBy, operatorId)
                        .set(WorkSubmissionDO::getVersion, request.getVersion() + 1)
        );
        if (updated != 1) {
            throw conflict("数据已被他人修改，请刷新后重试");
        }
        updateMaterialUrls(
                submissionId,
                request.getMaterialUrls(),
                operatorId,
                now
        );
        auditService.record(operatorId, "WORK_SUBMISSION_UPDATE", Map.of(
                "submission_id", String.valueOf(submissionId),
                "version", request.getVersion() + 1
        ));
        locked.setVersion(request.getVersion() + 1);
        locked.setUpdatedAt(now);
        return versionResponse(locked);
    }

    private WorkSubmissionVersionVO doSubmit(
            Long submissionId,
            Integer expectedVersion,
            Long operatorId
    ) {
        WorkSubmissionDO snapshot = requireSubmission(submissionId);
        TeamRegistrationDO registration = registrationMapper.selectActiveByIdForUpdate(
                snapshot.getRegistrationId()
        );
        WorkSubmissionDO locked = submissionMapper.selectByIdForUpdate(submissionId);
        if (locked == null || registration == null) {
            throw notFound("作品或报名轮次不存在");
        }
        if (!Objects.equals(locked.getVersion(), expectedVersion)) {
            throw conflict("数据已被他人修改，请刷新后重试");
        }
        TeamDO team = requireTeam(locked.getTeamId());
        teamAuthorizationService.requireLeader(team);
        requireDraft(locked);
        validateRegistrationForWrite(team, registration);
        requireCurrentRegistration(team, locked, registration);
        ContestEditionDO edition = requireEdition(locked.getEditionId());
        requireSubmissionWindow(edition);
        ContestTrackDO track = requireTrack(locked.getTrackIdSnapshot());
        validateSubmissionContent(locked, track);

        if (TrackTopicMode.PRESET_TOPICS.name().equals(locked.getTopicModeSnapshot())) {
            lockPresetTopic(locked, track, registration);
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        int updated = submissionMapper.update(
                null,
                Wrappers.<WorkSubmissionDO>lambdaUpdate()
                        .eq(WorkSubmissionDO::getId, locked.getId())
                        .eq(WorkSubmissionDO::getVersion, expectedVersion)
                        .eq(WorkSubmissionDO::getStatus, WorkSubmissionStatus.DRAFT.databaseValue())
                        .set(WorkSubmissionDO::getStatus, WorkSubmissionStatus.SUBMITTED.databaseValue())
                        .set(WorkSubmissionDO::getSubmitTime, now)
                        .set(WorkSubmissionDO::getLockTime, now)
                        .set(WorkSubmissionDO::getUpdatedAt, now)
                        .set(WorkSubmissionDO::getUpdatedBy, operatorId)
                        .set(WorkSubmissionDO::getVersion, expectedVersion + 1)
        );
        if (updated != 1) {
            throw conflict("作品状态已变化，请刷新后重试");
        }
        auditService.record(operatorId, "WORK_SUBMISSION_SUBMIT", Map.of(
                "submission_id", String.valueOf(submissionId),
                "registration_id", String.valueOf(registration.getId()),
                "version", expectedVersion + 1
        ));
        locked.setStatus(WorkSubmissionStatus.SUBMITTED.databaseValue());
        locked.setVersion(expectedVersion + 1);
        locked.setSubmitTime(now);
        locked.setLockTime(now);
        locked.setUpdatedAt(now);
        return versionResponse(locked);
    }

    private WorkSubmissionVersionVO doWithdraw(
            Long submissionId,
            Integer expectedVersion,
            Long operatorId
    ) {
        WorkSubmissionDO snapshot = requireSubmission(submissionId);
        TeamRegistrationDO registration = registrationMapper.selectActiveByIdForUpdate(
                snapshot.getRegistrationId()
        );
        WorkSubmissionDO locked = submissionMapper.selectByIdForUpdate(submissionId);
        if (locked == null || registration == null) {
            throw notFound("作品或报名轮次不存在");
        }
        if (!Objects.equals(locked.getVersion(), expectedVersion)) {
            throw conflict("数据已被他人修改，请刷新后重试");
        }
        TeamDO team = requireTeam(locked.getTeamId());
        teamAuthorizationService.requireLeader(team);
        if (!Integer.valueOf(WorkSubmissionStatus.SUBMITTED.databaseValue())
                .equals(locked.getStatus())) {
            throw invalidState("只有已提交作品可以撤回");
        }
        validateRegistrationForWrite(team, registration);
        if (!Objects.equals(team.getCurrentRegistrationId(), registration.getId())) {
            throw conflict("报名轮次已变化，请刷新后重试");
        }
        ContestEditionDO edition = requireEdition(locked.getEditionId());
        requireSubmissionWindow(edition);
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        int updated = submissionMapper.update(
                null,
                Wrappers.<WorkSubmissionDO>lambdaUpdate()
                        .eq(WorkSubmissionDO::getId, locked.getId())
                        .eq(WorkSubmissionDO::getVersion, expectedVersion)
                        .eq(WorkSubmissionDO::getStatus, WorkSubmissionStatus.SUBMITTED.databaseValue())
                        .set(WorkSubmissionDO::getStatus, WorkSubmissionStatus.WITHDRAWN.databaseValue())
                        .set(WorkSubmissionDO::getWithdrawnAt, now)
                        .set(WorkSubmissionDO::getUpdatedAt, now)
                        .set(WorkSubmissionDO::getUpdatedBy, operatorId)
                        .set(WorkSubmissionDO::getVersion, expectedVersion + 1)
        );
        if (updated != 1) {
            throw conflict("作品状态已变化，请刷新后重试");
        }
        auditService.record(operatorId, "WORK_SUBMISSION_WITHDRAW", Map.of(
                "submission_id", String.valueOf(submissionId),
                "version", expectedVersion + 1
        ));
        locked.setStatus(WorkSubmissionStatus.WITHDRAWN.databaseValue());
        locked.setVersion(expectedVersion + 1);
        locked.setWithdrawnAt(now);
        locked.setUpdatedAt(now);
        return versionResponse(locked);
    }

    private WorkMaterialFilesVO doSetFiles(
            Long submissionId,
            Long submissionMaterialId,
            List<Long> fileIds,
            Integer expectedVersion,
            Long operatorId
    ) {
        LockedDraft locked = lockDraftForFileWrite(submissionId, expectedVersion, operatorId);
        WorkSubmissionMaterialDO material = requireWritableFileMaterial(
                submissionId,
                submissionMaterialId
        );
        EditionWorkMaterialDO definition = requireMaterialDefinition(material);
        List<WorkFileDO> existing = workFileMapper
                .selectBySubmissionMaterialIdForUpdate(submissionMaterialId);
        List<Long> existingIds = existing.stream()
                .map(WorkFileDO::getFileId)
                .toList();
        if (existingIds.equals(fileIds)) {
            return materialFilesResponse(
                    submissionId,
                    submissionMaterialId,
                    existing,
                    locked.submission().getVersion()
            );
        }

        List<FileDO> files = new ArrayList<>();
        for (Long fileId : fileIds) {
            FileDO file = fileMapper.selectById(fileId);
            requireCompletedFile(
                    file,
                    operatorId,
                    locked.team().getId(),
                    definition
            );
            files.add(file);
        }
        validateSubmissionFileLimits(
                submissionId,
                existing,
                files,
                definition
        );

        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        for (WorkFileDO link : existing) {
            workFileMapper.deleteById(link.getId());
        }
        for (int index = 0; index < fileIds.size(); index++) {
            WorkFileDO inserted = new WorkFileDO();
            inserted.setSubmissionMaterialId(submissionMaterialId);
            inserted.setFileId(fileIds.get(index));
            inserted.setSortNo(index + 1);
            inserted.setCreatedAt(now);
            inserted.setCreatedBy(operatorId);
            inserted.setVersion(0);
            workFileMapper.insert(inserted);
        }
        int touched = submissionMapper.touch(
                submissionId, expectedVersion, operatorId, now
        );
        if (touched != 1) {
            throw conflict("作品状态已变化，请刷新后重试");
        }
        auditService.record(operatorId, "WORK_MATERIAL_FILES_SET", Map.of(
                "submission_id", String.valueOf(submissionId),
                "submission_material_id", String.valueOf(submissionMaterialId),
                "file_ids", fileIds,
                "version", expectedVersion + 1
        ));
        return new WorkMaterialFilesVO(
                String.valueOf(submissionId),
                String.valueOf(submissionMaterialId),
                fileIds.stream().map(String::valueOf).toList(),
                expectedVersion + 1
        );
    }

    private WorkMaterialFilesVO doRemoveFile(
            Long submissionId,
            Long submissionMaterialId,
            Long fileId,
            Integer expectedVersion,
            Long operatorId
    ) {
        LockedDraft locked = lockDraftForFileWrite(submissionId, expectedVersion, operatorId);
        requireWritableFileMaterial(submissionId, submissionMaterialId);
        WorkFileDO existing = workFileMapper.selectByMaterialAndFileForUpdate(
                submissionMaterialId,
                fileId
        );
        List<WorkFileDO> current = workFileMapper.selectBySubmissionMaterialId(
                submissionMaterialId
        );
        if (existing == null) {
            return materialFilesResponse(
                    submissionId,
                    submissionMaterialId,
                    current,
                    locked.submission().getVersion()
            );
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        workFileMapper.deleteById(existing.getId());
        int touched = submissionMapper.touch(
                submissionId, expectedVersion, operatorId, now
        );
        if (touched != 1) {
            throw conflict("作品状态已变化，请刷新后重试");
        }
        auditService.record(operatorId, "WORK_MATERIAL_FILE_REMOVE", Map.of(
                "submission_id", String.valueOf(submissionId),
                "submission_material_id", String.valueOf(submissionMaterialId),
                "file_id", String.valueOf(fileId),
                "version", expectedVersion + 1
        ));
        List<String> remaining = current.stream()
                .filter(link -> !Objects.equals(link.getFileId(), fileId))
                .map(link -> String.valueOf(link.getFileId()))
                .toList();
        return new WorkMaterialFilesVO(
                String.valueOf(submissionId),
                String.valueOf(submissionMaterialId),
                remaining,
                expectedVersion + 1
        );
    }

    private void validateSubmissionContent(
            WorkSubmissionDO submission,
            ContestTrackDO track
    ) {
        if (!hasText(submission.getWorkTitle())) {
            throw invalid("作品标题不能为空");
        }
        TrackTopicMode mode = parseTrackMode(submission.getTopicModeSnapshot());
        switch (mode) {
            case NO_TOPIC -> {
                if (submission.getTopicId() != null) {
                    throw conflict("无主题比赛不能关联赛题");
                }
            }
            case SINGLE_TOPIC -> {
                if (!hasText(submission.getSingleTopicTitleSnapshot())) {
                    throw conflict("统一主题配置缺失");
                }
            }
            case PRESET_TOPICS -> {
                ContestTopicDO topic = submission.getTopicId() == null
                        ? null : topicMapper.selectById(submission.getTopicId());
                validateTopic(topic, track);
            }
            case SELF_PROPOSED -> {
                if (!hasText(submission.getProjectName())
                        || !hasText(submission.getProjectDirection())
                        || !hasText(submission.getProjectDescription())) {
                    throw invalid("自拟项目必须填写项目名称、方向和简介");
                }
            }
        }
        List<WorkSubmissionMaterialDO> materials =
                submissionMaterialMapper.selectBySubmissionId(submission.getId());
        if (materials.size() > MAX_MATERIALS) {
            throw conflict("作品材料数量超过届次限制");
        }
        int totalFiles = 0;
        long totalBytes = 0;
        for (WorkSubmissionMaterialDO material : materials) {
            EditionWorkMaterialDO definition = requireMaterialDefinition(material);
            WorkMaterialMode materialMode = parseMaterialMode(
                    material.getMaterialModeSnapshot()
            );
            List<WorkFileDO> links = workFileMapper
                    .selectBySubmissionMaterialId(material.getId());
            if (links.size() > MAX_FILES_PER_MATERIAL) {
                throw conflict(material.getMaterialNameSnapshot()
                        + " 文件数量超过 20");
            }
            totalFiles += links.size();
            for (WorkFileDO link : links) {
                FileDO file = fileMapper.selectById(link.getFileId());
                if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
                    throw conflict(material.getMaterialNameSnapshot()
                            + " 包含已失效文件");
                }
                totalBytes = Math.addExact(
                        totalBytes,
                        file.getFileSize() == null ? 0 : file.getFileSize()
                );
            }
            if ("FILE".equals(material.getMaterialTypeSnapshot())) {
                if (hasText(material.getUrlValue())) {
                    throw conflict(material.getMaterialNameSnapshot()
                            + " 是文件材料，不能保存 URL");
                }
                if (materialMode == WorkMaterialMode.DISABLED && !links.isEmpty()) {
                    throw conflict(material.getMaterialNameSnapshot() + " 已关闭");
                }
                if (materialMode == WorkMaterialMode.REQUIRED && links.isEmpty()) {
                    throw invalid("必须完成材料：" + material.getMaterialNameSnapshot());
                }
            } else {
                if (!links.isEmpty()) {
                    throw conflict(material.getMaterialNameSnapshot()
                            + " 是 URL 材料，不能保存文件");
                }
                if (materialMode == WorkMaterialMode.DISABLED
                        && hasText(material.getUrlValue())) {
                    throw conflict(material.getMaterialNameSnapshot() + " 已关闭");
                }
                if (materialMode == WorkMaterialMode.REQUIRED
                        && !hasText(material.getUrlValue())) {
                    throw invalid("必须填写材料：" + material.getMaterialNameSnapshot());
                }
                if (hasText(material.getUrlValue())) {
                    int maxLength = definition.getMaxLength() == null
                            ? MAX_URL_LENGTH : definition.getMaxLength();
                    validateUrl(
                            material.getUrlValue(),
                            maxLength,
                            material.getMaterialNameSnapshot()
                    );
                }
            }
        }
        if (totalFiles > MAX_FILES_PER_SUBMISSION) {
            throw conflict("作品文件总数不能超过 100");
        }
        if (totalBytes > MAX_SUBMISSION_BYTES) {
            throw conflict("作品文件总大小不能超过 20 GiB");
        }
    }

    private void lockPresetTopic(
            WorkSubmissionDO submission,
            ContestTrackDO track,
            TeamRegistrationDO registration
    ) {
        WorkContentLockDO existing = contentLockMapper.selectByRegistrationForUpdate(
                registration.getId()
        );
        if (existing != null) {
            if (!Objects.equals(existing.getLockedTopicId(), submission.getTopicId())) {
                throw conflict("该报名对应的固定赛题已锁定，不能更换赛题");
            }
            return;
        }
        ContestTopicDO topic = submission.getTopicId() == null
                ? null : topicMapper.selectById(submission.getTopicId());
        validateTopic(topic, track);
        WorkContentLockDO lock = new WorkContentLockDO();
        lock.setRegistrationId(registration.getId());
        lock.setTrackIdSnapshot(track.getId());
        lock.setLockedTopicId(topic.getId());
        lock.setLockedTopicCodeSnapshot(topic.getTopicCode());
        lock.setLockedTopicNameSnapshot(topic.getTopicName());
        lock.setLockedAt(LocalDateTime.now(clock.withZone(BUSINESS_ZONE)));
        try {
            contentLockMapper.insert(lock);
        } catch (DuplicateKeyException exception) {
            throw conflict("该报名对应的固定赛题已锁定，不能更换赛题");
        }
    }

    private void applyContent(
            WorkSubmissionDO entity,
            RequestContent values,
            ContestTrackDO track,
            WorkContentLockDO lock,
            LocalDateTime now
    ) {
        entity.setWorkTitle(values.workTitle());
        entity.setSummary(values.summary());
        entity.setTrackIdSnapshot(track.getId());
        entity.setTrackNameSnapshot(track.getTrackName());
        entity.setTopicModeSnapshot(track.getTopicMode());
        entity.setSingleTopicTitleSnapshot(null);
        entity.setSingleTopicDescriptionSnapshot(null);
        entity.setTopicId(null);
        entity.setTopicCodeSnapshot(null);
        entity.setTopicNameSnapshot(null);
        entity.setTopicDescriptionSnapshot(null);
        entity.setProjectName(null);
        entity.setProjectDirection(null);
        entity.setProjectDescription(null);
        entity.setTechKeywords(null);
        entity.setInnovationSummary(null);

        TrackTopicMode mode = parseTrackMode(track.getTopicMode());
        switch (mode) {
            case SINGLE_TOPIC -> {
                entity.setSingleTopicTitleSnapshot(track.getSingleTopicTitle());
                entity.setSingleTopicDescriptionSnapshot(track.getSingleTopicDescription());
            }
            case PRESET_TOPICS -> {
                Long requestedTopicId = values.topicId();
                if (lock != null) {
                    if (requestedTopicId != null
                            && !Objects.equals(requestedTopicId, lock.getLockedTopicId())) {
                        throw conflict("该报名对应的固定赛题已锁定，不能更换赛题");
                    }
                    requestedTopicId = lock.getLockedTopicId();
                }
                if (requestedTopicId != null) {
                    ContestTopicDO topic = topicMapper.selectById(requestedTopicId);
                    validateTopic(topic, track);
                    entity.setTopicId(topic.getId());
                    entity.setTopicCodeSnapshot(topic.getTopicCode());
                    entity.setTopicNameSnapshot(topic.getTopicName());
                    entity.setTopicDescriptionSnapshot(topic.getTopicDescription());
                }
            }
            case SELF_PROPOSED -> {
                entity.setProjectName(values.projectName());
                entity.setProjectDirection(values.projectDirection());
                entity.setProjectDescription(values.projectDescription());
                entity.setTechKeywords(values.techKeywords());
                entity.setInnovationSummary(values.innovationSummary());
            }
            case NO_TOPIC -> {
                // No topic or project content.
            }
        }
        entity.setUpdatedAt(now);
    }

    private PreparedMaterials lockAndPrepareMaterials(
            Long editionId,
            Long operatorId,
            LocalDateTime now
    ) {
        EditionWorkConfigDO config = configMapper.selectByEditionIdForUpdate(editionId);
        if (config == null) {
            config = new EditionWorkConfigDO();
            config.setEditionId(editionId);
            config.setMaterialVersion(0);
            config.setRubricVersion(0);
            config.setCreatedAt(now);
            config.setCreatedBy(operatorId);
            config.setUpdatedAt(now);
            config.setUpdatedBy(operatorId);
            configMapper.insert(config);
        }
        List<EditionWorkMaterialDO> materials = materialMapper
                .selectActiveByConfigIdForUpdate(config.getId()).stream()
                .filter(material -> parseMaterialMode(material.getMaterialMode())
                        != WorkMaterialMode.DISABLED)
                .toList();
        if (materials.size() > MAX_MATERIALS) {
            throw conflict("动态作品材料数量超过 20");
        }
        if (config.getMaterialFrozenAt() == null) {
            int updated = configMapper.update(
                    null,
                    Wrappers.<EditionWorkConfigDO>lambdaUpdate()
                            .eq(EditionWorkConfigDO::getId, config.getId())
                            .isNull(EditionWorkConfigDO::getMaterialFrozenAt)
                            .set(EditionWorkConfigDO::getMaterialFrozenAt, now)
                            .set(EditionWorkConfigDO::getUpdatedAt, now)
                            .set(EditionWorkConfigDO::getUpdatedBy, operatorId)
            );
            if (updated != 1) {
                throw conflict("作品材料配置已变化，请刷新后重试");
            }
            config.setMaterialFrozenAt(now);
        }
        return new PreparedMaterials(config.getMaterialVersion(), materials);
    }

    private void insertMaterialSnapshots(
            Long submissionId,
            List<EditionWorkMaterialDO> materials,
            Long operatorId,
            LocalDateTime now
    ) {
        for (EditionWorkMaterialDO material : materials) {
            WorkSubmissionMaterialDO snapshot = new WorkSubmissionMaterialDO();
            snapshot.setSubmissionId(submissionId);
            snapshot.setEditionMaterialId(material.getId());
            snapshot.setMaterialNameSnapshot(material.getMaterialName());
            snapshot.setMaterialTypeSnapshot(material.getMaterialType());
            snapshot.setMaterialModeSnapshot(material.getMaterialMode());
            snapshot.setVisibilitySnapshot(material.getVisibility());
            snapshot.setSortNoSnapshot(material.getSortNo());
            snapshot.setCreatedAt(now);
            snapshot.setCreatedBy(operatorId);
            snapshot.setUpdatedAt(now);
            snapshot.setUpdatedBy(operatorId);
            snapshot.setDeleted(0);
            snapshot.setVersion(0);
            submissionMaterialMapper.insert(snapshot);
        }
    }

    private void updateMaterialUrls(
            Long submissionId,
            List<WorkMaterialUrlUpdateRequest> updates,
            Long operatorId,
            LocalDateTime now
    ) {
        if (updates == null) {
            return;
        }
        List<WorkSubmissionMaterialDO> snapshots =
                submissionMaterialMapper.selectBySubmissionIdForUpdate(submissionId);
        Map<Long, WorkSubmissionMaterialDO> byId = snapshots.stream()
                .collect(java.util.stream.Collectors.toMap(
                        WorkSubmissionMaterialDO::getId,
                        value -> value
                ));
        Set<Long> seen = new java.util.HashSet<>();
        for (WorkMaterialUrlUpdateRequest update : updates) {
            if (update == null) {
                throw invalid("material_urls 项不能为空");
            }
            Long snapshotId = parseId(
                    update.getSubmissionMaterialId(),
                    "submission_material_id"
            );
            if (!seen.add(snapshotId)) {
                throw invalid("material_urls 中 submission_material_id 不能重复");
            }
            WorkSubmissionMaterialDO snapshot = byId.get(snapshotId);
            if (snapshot == null) {
                throw notFound("作品材料不存在或对当前用户不可见");
            }
            if (!"URL".equals(snapshot.getMaterialTypeSnapshot())) {
                throw invalid(snapshot.getMaterialNameSnapshot() + " 不是 URL 材料");
            }
            if (parseMaterialMode(snapshot.getMaterialModeSnapshot())
                    == WorkMaterialMode.DISABLED) {
                throw conflict(snapshot.getMaterialNameSnapshot() + " 已关闭");
            }
            EditionWorkMaterialDO definition = requireMaterialDefinition(snapshot);
            int maxLength = definition.getMaxLength() == null
                    ? MAX_URL_LENGTH : definition.getMaxLength();
            String normalized = validateUrl(
                    update.getUrlValue(),
                    maxLength,
                    snapshot.getMaterialNameSnapshot()
            );
            int updated = submissionMaterialMapper.update(
                    null,
                    Wrappers.<WorkSubmissionMaterialDO>lambdaUpdate()
                            .eq(WorkSubmissionMaterialDO::getId, snapshotId)
                            .eq(WorkSubmissionMaterialDO::getVersion,
                                    snapshot.getVersion())
                            .set(WorkSubmissionMaterialDO::getUrlValue, normalized)
                            .set(WorkSubmissionMaterialDO::getUpdatedAt, now)
                            .set(WorkSubmissionMaterialDO::getUpdatedBy, operatorId)
                            .set(WorkSubmissionMaterialDO::getVersion,
                                    snapshot.getVersion() + 1)
            );
            if (updated != 1) {
                throw conflict("作品材料已变化，请刷新后重试");
            }
        }
    }

    private LockedDraft lockDraftForFileWrite(
            Long submissionId,
            Integer expectedVersion,
            Long operatorId
    ) {
        WorkSubmissionDO snapshot = requireSubmission(submissionId);
        TeamRegistrationDO registration = registrationMapper.selectActiveByIdForUpdate(
                snapshot.getRegistrationId()
        );
        WorkSubmissionDO locked = submissionMapper.selectByIdForUpdate(submissionId);
        if (locked == null || registration == null) {
            throw notFound("作品或报名轮次不存在");
        }
        if (!Objects.equals(locked.getVersion(), expectedVersion)) {
            throw conflict("数据已被他人修改，请刷新后重试");
        }
        TeamDO team = requireTeam(locked.getTeamId());
        teamAuthorizationService.requireLeader(team);
        requireDraft(locked);
        validateRegistrationForWrite(team, registration);
        requireCurrentRegistration(team, locked, registration);
        ContestEditionDO edition = requireEdition(locked.getEditionId());
        requireSubmissionWindow(edition);
        return new LockedDraft(locked, team);
    }

    private WorkSubmissionMaterialDO requireWritableFileMaterial(
            Long submissionId,
            Long submissionMaterialId
    ) {
        WorkSubmissionMaterialDO material =
                submissionMaterialMapper.selectBySubmissionAndIdForUpdate(
                        submissionId, submissionMaterialId
                );
        if (material == null) {
            throw notFound("作品材料不存在或对当前用户不可见");
        }
        if (!"FILE".equals(material.getMaterialTypeSnapshot())) {
            throw invalid("该材料不是文件类型");
        }
        if (parseMaterialMode(material.getMaterialModeSnapshot())
                == WorkMaterialMode.DISABLED) {
            throw conflict("该作品材料已关闭");
        }
        return material;
    }

    private EditionWorkMaterialDO requireMaterialDefinition(
            WorkSubmissionMaterialDO snapshot
    ) {
        EditionWorkMaterialDO definition =
                materialMapper.selectById(snapshot.getEditionMaterialId());
        if (definition == null) {
            throw conflict("作品材料配置定义不存在");
        }
        return definition;
    }

    private void validateSubmissionFileLimits(
            Long submissionId,
            List<WorkFileDO> existing,
            List<FileDO> replacements,
            EditionWorkMaterialDO material
    ) {
        long currentTotalBytes = workFileMapper.sumFileSizeBySubmission(submissionId);
        long existingBytes = 0;
        for (WorkFileDO link : existing) {
            FileDO file = fileMapper.selectById(link.getFileId());
            existingBytes += file == null || file.getFileSize() == null
                    ? 0 : file.getFileSize();
        }
        long replacementBytes = 0;
        long maxBytes = material.getMaxFileSizeBytes() == null
                ? MAX_FILE_BYTES
                : Math.min(material.getMaxFileSizeBytes(), MAX_FILE_BYTES);
        for (FileDO file : replacements) {
            if (file.getFileSize() == null || file.getFileSize() <= 0) {
                throw invalid("文件内容为空");
            }
            if (file.getFileSize() > maxBytes) {
                throw invalid("文件大小超过材料限制");
            }
            replacementBytes += file.getFileSize();
        }
        long totalCount = workFileMapper.countBySubmission(submissionId)
                - existing.size() + replacements.size();
        if (totalCount > MAX_FILES_PER_SUBMISSION) {
            throw conflict("作品文件总数不能超过 100");
        }
        if (currentTotalBytes - existingBytes + replacementBytes
                > MAX_SUBMISSION_BYTES) {
            throw conflict("作品文件总大小不能超过 20 GiB");
        }
    }

    private RequestContent requestFields(WorkSubmissionCreateRequest request) {
        return new RequestContent(
                normalizeOptional(request.getWorkTitle(), 128),
                normalizeOptional(request.getSummary(), 500),
                parseOptionalId(request.getTopicId(), "topic_id"),
                normalizeOptional(request.getProjectName(), 128),
                normalizeOptional(request.getProjectDirection(), 64),
                normalizeOptional(request.getProjectDescription(), 1000),
                normalizeOptional(request.getTechKeywords(), 512),
                normalizeOptional(request.getInnovationSummary(), 500)
        );
    }

    private RequestContent requestFields(WorkSubmissionUpdateRequest request) {
        return new RequestContent(
                normalizeOptional(request.getWorkTitle(), 128),
                normalizeOptional(request.getSummary(), 500),
                parseOptionalId(request.getTopicId(), "topic_id"),
                normalizeOptional(request.getProjectName(), 128),
                normalizeOptional(request.getProjectDirection(), 64),
                normalizeOptional(request.getProjectDescription(), 1000),
                normalizeOptional(request.getTechKeywords(), 512),
                normalizeOptional(request.getInnovationSummary(), 500)
        );
    }

    private void requireCompletedFile(
            FileDO file,
            Long uploaderId,
            Long teamId,
            EditionWorkMaterialDO material
    ) {
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw notFound("文件不存在或对当前用户不可见");
        }
        if (!Objects.equals(file.getUploaderId(), uploaderId)) {
            throw forbidden("不能关联其他账号上传的文件");
        }
        if (workFileMapper.countOtherTeamReferences(file.getId(), teamId) > 0) {
            throw conflict("文件已关联其他队伍作品");
        }
        long uploadTasks = uploadTaskMapper.selectCount(
                Wrappers.<UploadTaskDO>lambdaQuery()
                        .eq(UploadTaskDO::getFileId, file.getId())
                        .eq(UploadTaskDO::getDeleted, 0)
        );
        if (uploadTasks > 0 && uploadTaskMapper.selectCount(
                Wrappers.<UploadTaskDO>lambdaQuery()
                        .eq(UploadTaskDO::getFileId, file.getId())
                        .eq(UploadTaskDO::getStatus, UPLOAD_COMPLETED)
                        .eq(UploadTaskDO::getDeleted, 0)
        ) == 0) {
            throw conflict("文件尚未完成上传或分片合并");
        }
        long maxBytes = material.getMaxFileSizeBytes() == null
                ? MAX_FILE_BYTES
                : Math.min(material.getMaxFileSizeBytes(), MAX_FILE_BYTES);
        fileContentValidator.validate(
                file,
                material.getAllowedExtensions(),
                maxBytes
        );
    }

    private List<WorkSubmissionMaterialVO> listMaterialSnapshots(
            Long submissionId,
            boolean blindReviewOnly
    ) {
        List<WorkSubmissionMaterialVO> result = new ArrayList<>();
        for (WorkSubmissionMaterialDO material :
                submissionMaterialMapper.selectBySubmissionId(submissionId)) {
            if (blindReviewOnly
                    && !"BLIND_REVIEW".equals(material.getVisibilitySnapshot())) {
                continue;
            }
            List<WorkFileVO> files = new ArrayList<>();
            for (WorkFileDO link :
                    workFileMapper.selectBySubmissionMaterialId(material.getId())) {
                FileDO file = fileMapper.selectById(link.getFileId());
                if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
                    continue;
                }
                files.add(new WorkFileVO(
                        String.valueOf(file.getId()),
                        file.getOriginalName(),
                        file.getMimeType(),
                        file.getFileSize() == null ? 0 : file.getFileSize()
                ));
            }
            result.add(new WorkSubmissionMaterialVO(
                    String.valueOf(material.getId()),
                    material.getMaterialNameSnapshot(),
                    material.getMaterialTypeSnapshot(),
                    material.getMaterialModeSnapshot(),
                    material.getVisibilitySnapshot(),
                    material.getSortNoSnapshot(),
                    material.getUrlValue(),
                    files
            ));
        }
        return result;
    }

    private WorkSubmissionDetailVO detailResponse(
            WorkSubmissionDO submission,
            List<WorkSubmissionMaterialVO> materials,
            boolean canEdit,
            boolean canSubmit,
            boolean canWithdraw
    ) {
        return new WorkSubmissionDetailVO(
                String.valueOf(submission.getId()),
                String.valueOf(submission.getTeamId()),
                String.valueOf(submission.getEditionId()),
                String.valueOf(submission.getRegistrationId()),
                submission.getVersionNo(),
                WorkSubmissionStatus.fromDatabaseValue(submission.getStatus()).name(),
                submission.getWorkTitle(),
                submission.getSummary(),
                submission.getTrackIdSnapshot() == null
                        ? null : String.valueOf(submission.getTrackIdSnapshot()),
                submission.getTrackNameSnapshot(),
                submission.getTopicModeSnapshot(),
                submission.getSingleTopicTitleSnapshot(),
                submission.getSingleTopicDescriptionSnapshot(),
                submission.getTopicId() == null ? null : String.valueOf(submission.getTopicId()),
                submission.getTopicCodeSnapshot(),
                submission.getTopicNameSnapshot(),
                submission.getTopicDescriptionSnapshot(),
                submission.getProjectName(),
                submission.getProjectDirection(),
                submission.getProjectDescription(),
                submission.getTechKeywords(),
                submission.getInnovationSummary(),
                materials,
                offset(submission.getSubmitTime()),
                offset(submission.getLockTime()),
                offset(submission.getWithdrawnAt()),
                submission.getVersion(),
                canEdit,
                canSubmit,
                canWithdraw
        );
    }

    private WorkSubmissionVersionVO versionResponse(WorkSubmissionDO submission) {
        return versionResponse(submission, null);
    }

    private WorkSubmissionVersionVO versionResponse(
            WorkSubmissionDO submission,
            Integer materialVersion
    ) {
        return new WorkSubmissionVersionVO(
                String.valueOf(submission.getId()),
                WorkSubmissionStatus.fromDatabaseValue(submission.getStatus()).name(),
                submission.getVersion(),
                submission.getVersionNo(),
                materialVersion
        );
    }

    private WorkMaterialFilesVO materialFilesResponse(
            Long submissionId,
            Long submissionMaterialId,
            List<WorkFileDO> files,
            int submissionVersion
    ) {
        return new WorkMaterialFilesVO(
                String.valueOf(submissionId),
                String.valueOf(submissionMaterialId),
                files.stream()
                        .sorted(Comparator.comparing(WorkFileDO::getSortNo))
                        .map(file -> String.valueOf(file.getFileId()))
                        .toList(),
                submissionVersion
        );
    }

    private boolean canRead(
            TeamDO team,
            ContestEditionDO edition,
            WorkSubmissionDO submission,
            Long userId,
            AuthorizationSnapshot snapshot,
            TeamReadScope scope
    ) {
        if (Objects.equals(userId, team.getLeaderId())) {
            return true;
        }
        if (Integer.valueOf(WorkSubmissionStatus.DRAFT.databaseValue())
                .equals(submission.getStatus())) {
            return false;
        }
        if (snapshot.roleCodes() != null
                && snapshot.roleCodes().stream().anyMatch(TEACHER_ROLES::contains)
                && Objects.equals(userId, team.getTeacherId())) {
            return true;
        }
        if (snapshot.roleCodes() != null
                && snapshot.roleCodes().stream().anyMatch(ADMIN_ROLES::contains)) {
            try {
                contestAuthorizationService.requireContestEventManageable(edition);
                return true;
            } catch (BizException ignored) {
                return false;
            }
        }
        return false;
    }

    private boolean writable(
            TeamDO team,
            ContestEditionDO edition,
            WorkSubmissionDO submission
    ) {
        if (!Integer.valueOf(TeamStatus.APPROVED.databaseValue()).equals(team.getStatus())) {
            return false;
        }
        if (!Objects.equals(team.getCurrentRegistrationId(), submission.getRegistrationId())) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        return submissionOpen(edition, now);
    }

    private void validateRegistrationForWrite(
            TeamDO team,
            TeamRegistrationDO registration
    ) {
        if (!Integer.valueOf(TeamStatus.APPROVED.databaseValue()).equals(team.getStatus())) {
            throw conflict("报名尚未终审通过，不能操作作品");
        }
        if (!"APPROVED".equals(registration.getStatus())) {
            throw conflict("当前报名轮次不是已通过状态");
        }
        if (!Objects.equals(team.getEditionId(), registration.getEditionId())) {
            throw conflict("队伍与报名届次不匹配");
        }
    }

    private void requireCurrentRegistration(
            TeamDO team,
            WorkSubmissionDO submission,
            TeamRegistrationDO registration
    ) {
        if (!Objects.equals(team.getCurrentRegistrationId(), registration.getId())
                || !Objects.equals(submission.getRegistrationId(), registration.getId())) {
            throw conflict("报名轮次已变化，请刷新后重试");
        }
    }

    private void requireSubmissionWindow(ContestEditionDO edition) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        if (!submissionOpen(edition, now)) {
            if (edition.getWorkDeadline() != null
                    && !now.isBefore(edition.getWorkDeadline())) {
                throw new BizException(
                        ErrorCode.BUSINESS_DEADLINE_PASSED.getCode(),
                        "作品提交已截止"
                );
            }
            throw invalidState("当前届次不在作品提交阶段");
        }
    }

    private boolean submissionOpen(ContestEditionDO edition, LocalDateTime now) {
        EditionStatus status = EditionStatus.fromDatabaseValue(edition.getStatus());
        return (status == EditionStatus.REGISTERING || status == EditionStatus.SUBMITTING)
                && edition.getWorkDeadline() != null
                && now.isBefore(edition.getWorkDeadline());
    }

    private void requireDraft(WorkSubmissionDO submission) {
        if (!Integer.valueOf(WorkSubmissionStatus.DRAFT.databaseValue())
                .equals(submission.getStatus())) {
            throw invalidState("当前作品版本不是草稿");
        }
    }

    private void validateTopic(ContestTopicDO topic, ContestTrackDO track) {
        if (topic == null
                || Integer.valueOf(1).equals(topic.getDeleted())
                || !Integer.valueOf(1).equals(topic.getStatus())
                || !Objects.equals(topic.getTrackId(), track.getId())) {
            throw conflict("所选固定赛题不存在、已停用或不属于当前赛道");
        }
    }

    private String validateUrl(String value, Integer maxLength, String label) {
        String normalized = normalizeOptional(value, maxLength == null ? 1000 : maxLength);
        if (normalized == null) {
            return null;
        }
        try {
            URI uri = URI.create(normalized);
            String scheme = uri.getScheme();
            if (scheme == null
                    || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    || uri.getHost() == null) {
                throw invalid(label + " 必须为合法 HTTP/HTTPS URL");
            }
            return normalized;
        } catch (IllegalArgumentException exception) {
            throw invalid(label + " 必须为合法 HTTP/HTTPS URL");
        }
    }

    private String contentSummary(WorkSubmissionDO submission) {
        TrackTopicMode mode = parseTrackMode(submission.getTopicModeSnapshot());
        return switch (mode) {
            case SINGLE_TOPIC -> submission.getSingleTopicTitleSnapshot();
            case PRESET_TOPICS -> submission.getTopicNameSnapshot();
            case SELF_PROPOSED -> submission.getProjectName();
            case NO_TOPIC -> submission.getWorkTitle();
        };
    }

    private WorkSubmissionDO requireSubmission(Long id) {
        WorkSubmissionDO submission = id == null ? null : submissionMapper.selectById(id);
        if (submission == null) {
            throw notFound("作品版本不存在");
        }
        return submission;
    }

    private TeamDO requireTeam(Long id) {
        TeamDO team = id == null ? null : teamMapper.selectById(id);
        if (team == null) {
            throw notFound("队伍不存在");
        }
        return team;
    }

    private ContestEditionDO requireEdition(Long id) {
        ContestEditionDO edition = id == null ? null : editionMapper.selectById(id);
        if (edition == null) {
            throw notFound("届次不存在");
        }
        return edition;
    }

    private ContestTrackDO requireTrack(Long id) {
        ContestTrackDO track = id == null ? null : trackMapper.selectById(id);
        if (track == null) {
            throw conflict("报名赛道不存在");
        }
        return track;
    }

    private WorkSubmissionStatus parseOptionalStatus(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return WorkSubmissionStatus.parse(value);
        } catch (IllegalArgumentException exception) {
            throw invalid("status 参数非法");
        }
    }

    private TrackTopicMode parseTrackMode(String value) {
        try {
            return TrackTopicMode.parse(value);
        } catch (IllegalArgumentException exception) {
            throw conflict("作品内容模式配置非法");
        }
    }

    private WorkMaterialMode parseMaterialMode(String value) {
        try {
            return WorkMaterialMode.parse(value);
        } catch (IllegalArgumentException exception) {
            throw conflict("作品材料配置非法");
        }
    }

    private boolean containsKeyword(TeamDO team, WorkSubmissionDO submission, String keyword) {
        return hasText(submission.getWorkTitle())
                && submission.getWorkTitle().toLowerCase(Locale.ROOT)
                .contains(keyword.toLowerCase(Locale.ROOT))
                || hasText(team.getTeamName())
                && team.getTeamName().toLowerCase(Locale.ROOT)
                .contains(keyword.toLowerCase(Locale.ROOT));
    }

    private String normalizeKeyword(String value) {
        String normalized = trimToNull(value);
        if (normalized != null && normalized.length() > 64) {
            throw invalid("keyword 不能超过 64 个字符");
        }
        return normalized;
    }

    private int normalizePage(Integer page) {
        if (page == null) {
            return 1;
        }
        if (page < 1) {
            throw invalid("page 必须大于等于 1");
        }
        return page;
    }

    private int normalizeSize(Integer size) {
        if (size == null) {
            return DEFAULT_PAGE_SIZE;
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw invalid("size 必须在 1-" + MAX_PAGE_SIZE + " 之间");
        }
        return size;
    }

    private String normalizeOptional(String value, int maxLength) {
        String normalized = trimToNull(value);
        if (normalized != null && normalized.length() > maxLength) {
            throw invalid("字段长度不能超过 " + maxLength);
        }
        return normalized;
    }

    private Long parseOptionalId(String value, String fieldName) {
        return hasText(value) ? parseId(value, fieldName) : null;
    }

    private Long parseId(String value, String fieldName) {
        if (!hasText(value)) {
            throw invalid(fieldName + " 不能为空");
        }
        try {
            long id = Long.parseLong(value.trim());
            if (id <= 0) {
                throw new NumberFormatException();
            }
            return id;
        } catch (NumberFormatException exception) {
            throw invalid(fieldName + " 必须为正整数");
        }
    }

    private List<Long> parseFileIds(List<String> values) {
        if (values == null) {
            throw invalid("file_ids 不能为空");
        }
        if (values.size() > MAX_FILES_PER_MATERIAL) {
            throw invalid("每项材料最多 20 个文件");
        }
        Set<Long> unique = new java.util.LinkedHashSet<>();
        for (String value : values) {
            Long id = parseId(value, "file_id");
            if (!unique.add(id)) {
                throw invalid("file_ids 不能重复");
            }
        }
        return List.copyOf(unique);
    }

    private void requirePositiveId(Long value, String fieldName) {
        if (value == null || value <= 0) {
            throw invalid(fieldName + " 必须为正整数");
        }
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private void requireVersion(Integer version) {
        if (version == null || version < 0) {
            throw invalid("version 必须为非负整数");
        }
    }

    private void requireIdempotencyKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw invalid("Idempotency-Key 必须为 1-64 位非空字符串");
        }
    }

    private Map<String, Object> createFingerprint(
            Long teamId,
            WorkSubmissionCreateRequest request
    ) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("team_id", String.valueOf(teamId));
        result.put("work_title", request.getWorkTitle());
        result.put("summary", request.getSummary());
        result.put("topic_id", request.getTopicId());
        result.put("project_name", request.getProjectName());
        result.put("project_direction", request.getProjectDirection());
        result.put("project_description", request.getProjectDescription());
        result.put("tech_keywords", request.getTechKeywords());
        result.put("innovation_summary", request.getInnovationSummary());
        return result;
    }

    private Map<String, Object> updateFingerprint(
            Long submissionId,
            WorkSubmissionUpdateRequest request
    ) {
        Map<String, Object> result = createFingerprintForUpdate(request);
        result.put("submission_id", String.valueOf(submissionId));
        result.put("version", request.getVersion());
        return result;
    }

    private Map<String, Object> createFingerprintForUpdate(WorkSubmissionUpdateRequest request) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("work_title", request.getWorkTitle());
        result.put("summary", request.getSummary());
        result.put("topic_id", request.getTopicId());
        result.put("project_name", request.getProjectName());
        result.put("project_direction", request.getProjectDirection());
        result.put("project_description", request.getProjectDescription());
        result.put("tech_keywords", request.getTechKeywords());
        result.put("innovation_summary", request.getInnovationSummary());
        result.put("material_urls", request.getMaterialUrls());
        return result;
    }

    private <T> T executeIdempotently(
            Long operatorId,
            String operation,
            String key,
            Object fingerprint,
            Class<T> resultType,
            Supplier<T> action
    ) {
        return idempotencyService.execute(
                new IdempotencyScope(
                        IdempotencyScope.PrincipalType.USER,
                        String.valueOf(operatorId)
                ),
                operation,
                key,
                fingerprint,
                IDEMPOTENCY_TTL,
                resultType,
                action
        );
    }

    private OffsetDateTime offset(LocalDateTime value) {
        return value == null ? null : value.atOffset(BUSINESS_OFFSET);
    }

    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    private BizException forbidden(String message) {
        return new BizException(ErrorCode.DATA_FORBIDDEN.getCode(), message);
    }

    private BizException conflict(String message) {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), message);
    }

    private BizException invalidState(String message) {
        return new BizException(ErrorCode.INVALID_STATE_TRANSITION.getCode(), message);
    }

    private BizException notFound(String message) {
        return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), message);
    }

    private record RequestContent(
            String workTitle,
            String summary,
            Long topicId,
            String projectName,
            String projectDirection,
            String projectDescription,
            String techKeywords,
            String innovationSummary
    ) {
    }

    private record PreparedMaterials(
            int materialVersion,
            List<EditionWorkMaterialDO> materials
    ) {
    }

    private record LockedDraft(
            WorkSubmissionDO submission,
            TeamDO team
    ) {
    }
}
