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
import com.campus.contest.module.work.dto.WorkSubmissionCreateRequest;
import com.campus.contest.module.work.dto.WorkSubmissionPageQuery;
import com.campus.contest.module.work.dto.WorkSubmissionUpdateRequest;
import com.campus.contest.module.work.entity.EditionWorkPolicyDO;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.entity.UploadTaskDO;
import com.campus.contest.module.work.entity.WorkContentLockDO;
import com.campus.contest.module.work.entity.WorkFileDO;
import com.campus.contest.module.work.entity.WorkSubmissionDO;
import com.campus.contest.module.work.enums.WorkFileType;
import com.campus.contest.module.work.enums.WorkMaterialMode;
import com.campus.contest.module.work.enums.WorkSubmissionStatus;
import com.campus.contest.module.work.mapper.EditionWorkPolicyMapper;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.UploadTaskMapper;
import com.campus.contest.module.work.mapper.WorkContentLockMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.module.work.service.WorkAuditService;
import com.campus.contest.module.work.service.WorkSubmissionService;
import com.campus.contest.module.work.vo.WorkFileVO;
import com.campus.contest.module.work.vo.WorkSubmissionDetailVO;
import com.campus.contest.module.work.vo.WorkSubmissionItemVO;
import com.campus.contest.module.work.vo.WorkSubmissionPageVO;
import com.campus.contest.module.work.vo.WorkSubmissionVersionVO;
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
    private final EditionWorkPolicyMapper policyMapper;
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
    public WorkSubmissionVersionVO setFile(
            Long submissionId,
            String fileType,
            WorkFileSetRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalid("请求体不能为空");
        }
        requireVersion(request.getVersion());
        requireIdempotencyKey(idempotencyKey);
        WorkFileType type = parseFileType(fileType);
        Long fileId = parseId(request.getFileId(), "file_id");
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("submission_id", String.valueOf(submissionId));
        fingerprint.put("file_type", type.name());
        fingerprint.put("file_id", String.valueOf(fileId));
        fingerprint.put("version", request.getVersion());
        return executeIdempotently(
                operatorId, "WORK_FILE_SET", idempotencyKey, fingerprint,
                WorkSubmissionVersionVO.class,
                () -> transactionTemplate.execute(status ->
                        doSetFile(submissionId, type, fileId, request.getVersion(), operatorId)
                )
        );
    }

    @Override
    public WorkSubmissionVersionVO removeFile(
            Long submissionId,
            String fileType,
            Integer version,
            String idempotencyKey
    ) {
        requireVersion(version);
        requireIdempotencyKey(idempotencyKey);
        WorkFileType type = parseFileType(fileType);
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = Map.of(
                "submission_id", String.valueOf(submissionId),
                "file_type", type.name(),
                "version", version
        );
        return executeIdempotently(
                operatorId, "WORK_FILE_REMOVE", idempotencyKey, fingerprint,
                WorkSubmissionVersionVO.class,
                () -> transactionTemplate.execute(status ->
                        doRemoveFile(submissionId, type, version, operatorId)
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
        boolean canEdit = leader
                && status == WorkSubmissionStatus.DRAFT
                && writable(team, edition, submission);
        boolean canSubmit = canEdit;
        boolean canWithdraw = leader
                && status == WorkSubmissionStatus.SUBMITTED
                && writable(team, edition, submission);
        List<WorkFileVO> files = listFiles(submission.getId());
        return detailResponse(submission, files, canEdit, canSubmit, canWithdraw);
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
        EditionWorkPolicyDO policy = policyMapper.selectByEditionIdForUpdate(edition.getId());
        if (policy == null) {
            throw notFound("届次作品材料配置不存在");
        }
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
                policy,
                now
        );
        entity.setCreatedAt(now);
        entity.setCreatedBy(operatorId);
        entity.setUpdatedAt(now);
        entity.setUpdatedBy(operatorId);
        entity.setDeleted(0);
        entity.setVersion(0);
        submissionMapper.insert(entity);
        auditService.record(operatorId, "WORK_SUBMISSION_CREATE", Map.of(
                "team_id", String.valueOf(teamId),
                "registration_id", String.valueOf(registration.getId()),
                "submission_id", String.valueOf(entity.getId()),
                "version_no", entity.getVersionNo()
        ));
        return versionResponse(entity);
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
        EditionWorkPolicyDO policy = requirePolicy(edition.getId());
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
                policy,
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
                        .set(WorkSubmissionDO::getDemoVideoUrl, locked.getDemoVideoUrl())
                        .set(WorkSubmissionDO::getGitRepoUrl, locked.getGitRepoUrl())
                        .set(WorkSubmissionDO::getUpdatedAt, now)
                        .set(WorkSubmissionDO::getUpdatedBy, operatorId)
                        .set(WorkSubmissionDO::getVersion, request.getVersion() + 1)
        );
        if (updated != 1) {
            throw conflict("数据已被他人修改，请刷新后重试");
        }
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
        EditionWorkPolicyDO policy = requirePolicy(edition.getId());
        ContestTrackDO track = requireTrack(locked.getTrackIdSnapshot());
        validateSubmissionContent(locked, track, registration, policy);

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

    private WorkSubmissionVersionVO doSetFile(
            Long submissionId,
            WorkFileType type,
            Long fileId,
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
        EditionWorkPolicyDO policy = requirePolicy(edition.getId());
        MaterialRule rule = materialRule(policy, type);
        if (WorkMaterialMode.DISABLED.name().equals(rule.mode())) {
            throw invalid("该届次未启用此作品材料");
        }
        FileDO file = fileMapper.selectById(fileId);
        requireCompletedFile(file, operatorId, team.getId(), type, rule);
        WorkFileDO existing = workFileMapper.selectBySubmissionAndTypeForUpdate(
                submissionId,
                type.databaseValue()
        );
        if (existing != null && Objects.equals(existing.getFileId(), fileId)) {
            return versionResponse(locked);
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        if (existing == null) {
            WorkFileDO inserted = new WorkFileDO();
            inserted.setSubmissionId(submissionId);
            inserted.setFileId(fileId);
            inserted.setFileType(type.databaseValue());
            inserted.setSortNo(0);
            inserted.setCreatedAt(now);
            inserted.setCreatedBy(operatorId);
            inserted.setVersion(0);
            workFileMapper.insert(inserted);
        } else {
            int updated = workFileMapper.update(
                    null,
                    Wrappers.<WorkFileDO>lambdaUpdate()
                            .eq(WorkFileDO::getId, existing.getId())
                            .set(WorkFileDO::getFileId, fileId)
                            .set(WorkFileDO::getVersion, existing.getVersion() + 1)
            );
            if (updated != 1) {
                throw conflict("附件状态已变化，请刷新后重试");
            }
        }
        int touched = submissionMapper.touch(submissionId, expectedVersion, operatorId, now);
        if (touched != 1) {
            throw conflict("作品状态已变化，请刷新后重试");
        }
        auditService.record(operatorId, "WORK_FILE_SET", Map.of(
                "submission_id", String.valueOf(submissionId),
                "file_type", type.name(),
                "file_id", String.valueOf(fileId),
                "version", expectedVersion + 1
        ));
        locked.setVersion(expectedVersion + 1);
        locked.setUpdatedAt(now);
        return versionResponse(locked);
    }

    private WorkSubmissionVersionVO doRemoveFile(
            Long submissionId,
            WorkFileType type,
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
        WorkFileDO existing = workFileMapper.selectBySubmissionAndTypeForUpdate(
                submissionId,
                type.databaseValue()
        );
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        if (existing != null) {
            workFileMapper.deleteById(existing.getId());
            int touched = submissionMapper.touch(submissionId, expectedVersion, operatorId, now);
            if (touched != 1) {
                throw conflict("作品状态已变化，请刷新后重试");
            }
            auditService.record(operatorId, "WORK_FILE_REMOVE", Map.of(
                    "submission_id", String.valueOf(submissionId),
                    "file_type", type.name(),
                    "version", expectedVersion + 1
            ));
            locked.setVersion(expectedVersion + 1);
            locked.setUpdatedAt(now);
        }
        return versionResponse(locked);
    }

    private void validateSubmissionContent(
            WorkSubmissionDO submission,
            ContestTrackDO track,
            TeamRegistrationDO registration,
            EditionWorkPolicyDO policy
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
        List<WorkFileDO> files = workFileMapper.selectBySubmissionId(submission.getId());
        validateRequiredMaterial(
                WorkFileType.MAIN_DOCUMENT,
                policy.getMainMaterialMode(),
                files.stream().anyMatch(file ->
                        Integer.valueOf(WorkFileType.MAIN_DOCUMENT.databaseValue())
                                .equals(file.getFileType()))
        );
        validateRequiredMaterial(
                WorkFileType.CODE_ARCHIVE,
                policy.getCodeArchiveMode(),
                files.stream().anyMatch(file ->
                        Integer.valueOf(WorkFileType.CODE_ARCHIVE.databaseValue())
                                .equals(file.getFileType()))
        );
        validateMaterialValue(
                policy.getDemoVideoMode(),
                submission.getDemoVideoUrl(),
                "演示视频链接"
        );
        validateMaterialValue(
                policy.getGitRepoMode(),
                submission.getGitRepoUrl(),
                "Git 仓库地址"
        );
        validateUrl(
                submission.getDemoVideoUrl(),
                policy.getDemoVideoMaxLength(),
                "演示视频链接"
        );
        validateUrl(
                submission.getGitRepoUrl(),
                policy.getGitRepoMaxLength(),
                "Git 仓库地址"
        );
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
            EditionWorkPolicyDO policy,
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
        requireMaterialEnabled(
                policy.getDemoVideoMode(),
                values.demoVideoUrl(),
                "演示视频链接"
        );
        requireMaterialEnabled(
                policy.getGitRepoMode(),
                values.gitRepoUrl(),
                "Git 仓库地址"
        );
        entity.setDemoVideoUrl(validateUrl(
                values.demoVideoUrl(),
                policy.getDemoVideoMaxLength(),
                "演示视频链接"
        ));
        entity.setGitRepoUrl(validateUrl(
                values.gitRepoUrl(),
                policy.getGitRepoMaxLength(),
                "Git 仓库地址"
        ));
        entity.setUpdatedAt(now);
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
                normalizeOptional(request.getInnovationSummary(), 500),
                normalizeOptional(request.getDemoVideoUrl(), 1000),
                normalizeOptional(request.getGitRepoUrl(), 1000)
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
                normalizeOptional(request.getInnovationSummary(), 500),
                normalizeOptional(request.getDemoVideoUrl(), 1000),
                normalizeOptional(request.getGitRepoUrl(), 1000)
        );
    }

    private void requireCompletedFile(
            FileDO file,
            Long uploaderId,
            Long teamId,
            WorkFileType type,
            MaterialRule rule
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
        fileContentValidator.validate(file, type, rule.extensions(), rule.maxMb());
    }

    private List<WorkFileVO> listFiles(Long submissionId) {
        List<WorkFileVO> result = new ArrayList<>();
        for (WorkFileDO link : workFileMapper.selectBySubmissionId(submissionId)) {
            FileDO file = fileMapper.selectById(link.getFileId());
            if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
                continue;
            }
            result.add(new WorkFileVO(
                    String.valueOf(file.getId()),
                    fileTypeName(link.getFileType()),
                    file.getOriginalName(),
                    file.getMimeType(),
                    file.getFileSize() == null ? 0 : file.getFileSize()
            ));
        }
        return result;
    }

    private WorkSubmissionDetailVO detailResponse(
            WorkSubmissionDO submission,
            List<WorkFileVO> files,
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
                submission.getDemoVideoUrl(),
                submission.getGitRepoUrl(),
                files,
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
        return new WorkSubmissionVersionVO(
                String.valueOf(submission.getId()),
                WorkSubmissionStatus.fromDatabaseValue(submission.getStatus()).name(),
                submission.getVersion(),
                submission.getVersionNo()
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
            if (edition.getWorkDeadline() != null && now.isAfter(edition.getWorkDeadline())) {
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
                && !now.isAfter(edition.getWorkDeadline());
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

    private void validateRequiredMaterial(
            WorkFileType type,
            String modeValue,
            boolean present
    ) {
        WorkMaterialMode mode = parseMaterialMode(modeValue);
        if (mode == WorkMaterialMode.DISABLED && present) {
            throw conflict(type.name() + " 已在当前届次禁用");
        }
        if (mode == WorkMaterialMode.REQUIRED && !present) {
            throw invalid(type == WorkFileType.MAIN_DOCUMENT
                    ? "必须上传作品主文件"
                    : "必须上传代码/作品压缩包");
        }
    }

    private void validateMaterialValue(String modeValue, String value, String label) {
        WorkMaterialMode mode = parseMaterialMode(modeValue);
        if (mode == WorkMaterialMode.DISABLED && hasText(value)) {
            throw conflict(label + " 已在当前届次禁用");
        }
        if (mode == WorkMaterialMode.REQUIRED && !hasText(value)) {
            throw invalid("必须填写" + label);
        }
    }

    private void requireMaterialEnabled(String modeValue, String value, String label) {
        if (parseMaterialMode(modeValue) == WorkMaterialMode.DISABLED && hasText(value)) {
            throw conflict(label + " 已在当前届次禁用");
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

    private MaterialRule materialRule(EditionWorkPolicyDO policy, WorkFileType type) {
        if (type == WorkFileType.MAIN_DOCUMENT) {
            return new MaterialRule(
                    policy.getMainMaterialMode(),
                    policy.getMainMaterialExtensions(),
                    policy.getMainMaterialMaxMb()
            );
        }
        return new MaterialRule(
                policy.getCodeArchiveMode(),
                policy.getCodeArchiveExtensions(),
                policy.getCodeArchiveMaxMb()
        );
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

    private EditionWorkPolicyDO requirePolicy(Long editionId) {
        EditionWorkPolicyDO policy = policyMapper.selectByEditionId(editionId);
        if (policy == null) {
            throw conflict("届次作品材料尚未配置");
        }
        return policy;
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

    private WorkFileType parseFileType(String value) {
        try {
            return WorkFileType.parse(value);
        } catch (IllegalArgumentException exception) {
            throw invalid(exception.getMessage());
        }
    }

    private String fileTypeName(Integer fileType) {
        for (WorkFileType type : WorkFileType.values()) {
            if (Integer.valueOf(type.databaseValue()).equals(fileType)) {
                return type.name();
            }
        }
        return String.valueOf(fileType);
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
        result.put("demo_video_url", request.getDemoVideoUrl());
        result.put("git_repo_url", request.getGitRepoUrl());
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
        result.put("demo_video_url", request.getDemoVideoUrl());
        result.put("git_repo_url", request.getGitRepoUrl());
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
            String innovationSummary,
            String demoVideoUrl,
            String gitRepoUrl
    ) {
    }

    private record MaterialRule(
            String mode,
            String extensions,
            Integer maxMb
    ) {
    }
}
