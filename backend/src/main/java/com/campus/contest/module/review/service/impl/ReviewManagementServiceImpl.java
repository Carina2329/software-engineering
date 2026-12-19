package com.campus.contest.module.review.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.review.dto.ReviewDtos;
import com.campus.contest.module.review.entity.ReviewAssignmentDO;
import com.campus.contest.module.review.entity.ReviewRubricDO;
import com.campus.contest.module.review.entity.ReviewScoreDO;
import com.campus.contest.module.review.mapper.AvailableReviewerMapper;
import com.campus.contest.module.review.mapper.AvailableReviewerRow;
import com.campus.contest.module.review.mapper.ReviewAssignmentMapper;
import com.campus.contest.module.review.mapper.ReviewRubricMapper;
import com.campus.contest.module.review.mapper.ReviewScoreMapper;
import com.campus.contest.module.review.service.ReviewManagementService;
import com.campus.contest.module.review.vo.ReviewVos;
import com.campus.contest.module.system.dto.AuthorizationSnapshot;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.entity.WorkFileDO;
import com.campus.contest.module.work.entity.WorkSubmissionDO;
import com.campus.contest.module.work.entity.WorkSubmissionMaterialDO;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMaterialMapper;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class ReviewManagementServiceImpl implements ReviewManagementService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final ZoneOffset OFFSET = ZoneOffset.ofHours(8);
    private static final Duration TTL = Duration.ofHours(24);
    private static final Set<String> ADMIN_ROLES = Set.of(
            "ADMIN", "SCHOOL_ADMIN", "PROVINCE_ADMIN",
            "NATIONAL_ADMIN", "EVENT_MANAGER"
    );
    private static final Map<Integer, String> STATUS = Map.of(
            1, "PENDING", 2, "IN_PROGRESS", 3, "SUBMITTED", 4, "CANCELLED"
    );
    private static final int PENDING = 1;
    private static final int IN_PROGRESS = 2;
    private static final int SUBMITTED = 3;
    private static final int CANCELLED = 4;
    private static final String BLIND_REVIEW = "BLIND_REVIEW";

    private final ReviewRubricMapper rubricMapper;
    private final ReviewAssignmentMapper assignmentMapper;
    private final ReviewScoreMapper scoreMapper;
    private final AvailableReviewerMapper reviewerMapper;
    private final EditionWorkConfigMapper configMapper;
    private final ContestEditionMapper editionMapper;
    private final WorkSubmissionMapper submissionMapper;
    private final WorkSubmissionMaterialMapper submissionMaterialMapper;
    private final WorkFileMapper workFileMapper;
    private final FileMapper fileMapper;
    private final ContestAuthorizationService authorizationService;
    private final AuthorizationSnapshotService snapshotService;
    private final CurrentUserProvider currentUserProvider;
    private final IdempotencyService idempotencyService;
    private final ContestAuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Override
    public ReviewVos.RubricPageVO listRubrics(Long editionId) {
        requireRubricRead(editionId);
        EditionWorkConfigDO config = configMapper.selectByEditionId(editionId);
        List<ReviewVos.RubricVO> items = rubricMapper.selectActiveByEdition(editionId)
                .stream()
                .map(this::rubricVO)
                .toList();
        return new ReviewVos.RubricPageVO(
                config == null ? 0 : config.getRubricVersion(),
                config == null || config.getRubricFrozenAt() == null
                        ? null
                        : config.getRubricFrozenAt().atOffset(OFFSET),
                items
        );
    }

    @Override
    public ReviewVos.RubricVersionVO createRubric(
            Long editionId, ReviewDtos.RubricCreateRequest request, String key) {
        requireKey(key);
        ContestEditionDO edition = managedEdition(editionId);
        Long userId = currentUserProvider.requireUserId();
        BigDecimal weight = weight(request.getWeight());
        String name = text(request.getDimensionName(), "dimension_name", 64);
        Map<String, Object> fp = Map.of("edition_id", editionId, "name", name,
                "weight", weight, "sort", request.getSortNo(),
                "description", Objects.toString(request.getDescription(), ""));
        return execute(userId, "REVIEW_RUBRIC_CREATE", key, fp,
                ReviewVos.RubricVersionVO.class,
                () -> transactionTemplate.execute(s -> doCreateRubric(
                        edition, name, weight, request.getDescription(),
                        request.getSortNo(), userId)));
    }

    private ReviewVos.RubricVersionVO doCreateRubric(
            ContestEditionDO edition, String name, BigDecimal weight,
            String description, int sortNo, Long userId) {
        EditionWorkConfigDO config = lockConfig(edition.getId());
        requireUnfrozen(config);
        List<ReviewRubricDO> rows = rubricMapper.selectActiveByEditionForUpdate(edition.getId());
        if (rows.size() >= 10) throw conflict("评分维度不能超过 10 个");
        if (rows.stream().anyMatch(r -> r.getDimensionName().equals(name)))
            throw conflict("评分维度名称已存在");
        if (rows.stream().anyMatch(r -> Objects.equals(r.getSortNo(), sortNo)))
            throw conflict("评分维度排序号不能重复");
        LocalDateTime now = now();
        ReviewRubricDO row = new ReviewRubricDO();
        row.setEditionId(edition.getId()); row.setDimensionName(name);
        row.setWeight(weight); row.setScoreRange("0-100");
        row.setDescription(trim(description)); row.setSortNo(sortNo);
        row.setCreatedAt(now); row.setCreatedBy(userId);
        row.setUpdatedAt(now); row.setUpdatedBy(userId);
        row.setDeleted(0); row.setVersion(0);
        try { rubricMapper.insert(row); } catch (DuplicateKeyException e) {
            throw conflict("评分维度名称已存在");
        }
        int version = bumpRubricVersion(config, userId, now);
        audit(userId, "REVIEW_RUBRIC_CREATE", row.getId(), edition.getId());
        return new ReviewVos.RubricVersionVO(String.valueOf(row.getId()), 0, version);
    }

    @Override
    public ReviewVos.RubricVersionVO updateRubric(
            Long rubricId, ReviewDtos.RubricUpdateRequest request, String key) {
        requireKey(key);
        requireVersion(request == null ? null : request.getVersion());
        Long userId = currentUserProvider.requireUserId();
        ReviewRubricDO snapshot = requireRubric(rubricId);
        managedEdition(snapshot.getEditionId());
        Map<String, Object> fp = Map.of("rubric_id", rubricId,
                "version", request.getVersion(), "name", Objects.toString(request.getDimensionName(), ""),
                "weight", Objects.toString(request.getWeight(), ""),
                "description", Objects.toString(request.getDescription(), ""),
                "sort", Objects.toString(request.getSortNo(), ""));
        return execute(userId, "REVIEW_RUBRIC_UPDATE", key, fp,
                ReviewVos.RubricVersionVO.class,
                () -> transactionTemplate.execute(s -> doUpdateRubric(
                        rubricId, snapshot.getEditionId(), request, userId)));
    }

    private ReviewVos.RubricVersionVO doUpdateRubric(
            Long id, Long editionId, ReviewDtos.RubricUpdateRequest request, Long userId) {
        EditionWorkConfigDO config = lockConfig(editionId);
        requireUnfrozen(config);
        ReviewRubricDO row = rubricMapper.selectByIdForUpdate(id);
        if (row == null || !Objects.equals(row.getEditionId(), editionId))
            throw notFound("评分维度不存在");
        List<ReviewRubricDO> rows = rubricMapper.selectActiveByEditionForUpdate(editionId);
        String name = request.getDimensionName() == null ? row.getDimensionName()
                : text(request.getDimensionName(), "dimension_name", 64);
        BigDecimal weight = request.getWeight() == null ? row.getWeight()
                : weight(request.getWeight());
        int sort = request.getSortNo() == null ? row.getSortNo() : request.getSortNo();
        String description = request.getDescription() == null
                ? row.getDescription() : trim(request.getDescription());
        if (rows.stream().anyMatch(r -> !r.getId().equals(id)
                && r.getDimensionName().equals(name))) throw conflict("评分维度名称已存在");
        if (rows.stream().anyMatch(r -> !r.getId().equals(id)
                && r.getSortNo().equals(sort))) throw conflict("评分维度排序号不能重复");
        LocalDateTime now = now();
        int updated = rubricMapper.update(null, Wrappers.<ReviewRubricDO>lambdaUpdate()
                .eq(ReviewRubricDO::getId, id).eq(ReviewRubricDO::getVersion, request.getVersion())
                .set(ReviewRubricDO::getDimensionName, name)
                .set(ReviewRubricDO::getWeight, weight)
                .set(ReviewRubricDO::getDescription, description)
                .set(ReviewRubricDO::getSortNo, sort)
                .set(ReviewRubricDO::getUpdatedAt, now)
                .set(ReviewRubricDO::getUpdatedBy, userId)
                .set(ReviewRubricDO::getVersion, request.getVersion() + 1));
        if (updated != 1) throw conflict("评分维度已变化");
        int version = bumpRubricVersion(config, userId, now);
        audit(userId, "REVIEW_RUBRIC_UPDATE", id, row.getEditionId());
        return new ReviewVos.RubricVersionVO(String.valueOf(id), request.getVersion() + 1, version);
    }

    @Override
    public ReviewVos.RubricDeleteVO deleteRubric(
            Long rubricId, Integer rubricVersion, String key) {
        requireKey(key);
        requireVersion(rubricVersion);
        ReviewRubricDO snapshot = requireRubric(rubricId);
        managedEdition(snapshot.getEditionId());
        Long userId = currentUserProvider.requireUserId();
        return execute(userId, "REVIEW_RUBRIC_DELETE", key,
                Map.of("rubric_id", rubricId, "rubric_version", rubricVersion),
                ReviewVos.RubricDeleteVO.class,
                () -> transactionTemplate.execute(s -> {
                    EditionWorkConfigDO config = lockConfig(snapshot.getEditionId());
                    requireUnfrozen(config);
                    if (!Objects.equals(config.getRubricVersion(), rubricVersion))
                        throw conflict("评分维度配置版本冲突");
                    ReviewRubricDO row = rubricMapper.selectByIdForUpdate(rubricId);
                    if (row == null || !Objects.equals(row.getEditionId(), snapshot.getEditionId()))
                        throw notFound("评分维度不存在");
                    List<ReviewRubricDO> rows = rubricMapper.selectActiveByEditionForUpdate(
                            snapshot.getEditionId());
                    if (rows.size() <= 1) throw conflict("不能删除最后一个评分维度");
                    LocalDateTime now = now();
                    int updated = rubricMapper.update(null, Wrappers.<ReviewRubricDO>lambdaUpdate()
                            .eq(ReviewRubricDO::getId, rubricId)
                            .eq(ReviewRubricDO::getVersion, row.getVersion())
                            .set(ReviewRubricDO::getDeleted, 1)
                            .set(ReviewRubricDO::getDeletedAt, now)
                            .set(ReviewRubricDO::getUpdatedAt, now)
                            .set(ReviewRubricDO::getUpdatedBy, userId)
                            .set(ReviewRubricDO::getVersion, row.getVersion() + 1));
                    if (updated != 1) throw conflict("评分维度已变化");
                    int version = bumpRubricVersion(config, userId, now);
                    audit(userId, "REVIEW_RUBRIC_DELETE", rubricId, row.getEditionId());
                    return new ReviewVos.RubricDeleteVO(
                            String.valueOf(rubricId), true, version);
                }));
    }

    @Override
    public ReviewVos.AssignmentPageVO listAssignments(
            Long editionId, Long reviewerId, String status,
            int page, int size, String sort) {
        if (page < 1 || size < 1 || size > 100) throw invalid("page/size 参数非法");
        Integer statusValue = status == null ? null : parseStatus(status).getKey();
        Long userId = currentUserProvider.requireUserId();
        AuthorizationSnapshot snapshot = snapshotService.loadRequired(userId);
        boolean admin = snapshot.roleCodes() != null
                && snapshot.roleCodes().stream().anyMatch(ADMIN_ROLES::contains);
        if (!admin && reviewerId != null && !reviewerId.equals(userId))
            throw new BizException(ErrorCode.DATA_FORBIDDEN.getCode(), "评委只能查看自己的任务");
        List<ReviewAssignmentDO> rows = admin
                ? assignmentMapper.selectAll()
                : assignmentMapper.selectByReviewer(userId);
        List<ReviewAssignmentDO> filtered = new ArrayList<>(rows.stream()
                .filter(r -> !admin || canManage(r.getEditionId()))
                .filter(r -> admin || r.getStatus() != CANCELLED)
                .filter(r -> editionId == null || r.getEditionId().equals(editionId))
                .filter(r -> reviewerId == null || r.getReviewerId().equals(reviewerId))
                .filter(r -> statusValue == null || r.getStatus().equals(statusValue))
                .filter(r -> admin || r.getReviewerId().equals(userId))
                .toList());
        if (admin || trim(sort) != null) {
            applyAssignmentSort(filtered, sort);
        } else {
            filtered.sort(Comparator.comparingInt(ReviewAssignmentDO::getStatus)
                    .thenComparing(ReviewAssignmentDO::getCreatedAt,
                            Comparator.nullsLast(Comparator.reverseOrder())));
        }
        int from = Math.min((page - 1) * size, filtered.size());
        int to = Math.min(from + size, filtered.size());
        List<ReviewVos.AssignmentItemVO> items = filtered.subList(from, to).stream()
                .map(this::assignmentVO).toList();
        return new ReviewVos.AssignmentPageVO(items, filtered.size(), page, size,
                to < filtered.size());
    }

    private void applyAssignmentSort(List<ReviewAssignmentDO> rows, String sort) {
        String value = trim(sort);
        if (value == null) {
            rows.sort(Comparator.comparing(ReviewAssignmentDO::getCreatedAt,
                    Comparator.nullsLast(Comparator.reverseOrder())));
            return;
        }
        boolean descending = value.startsWith("-");
        String field = descending ? value.substring(1) : value;
        Comparator<ReviewAssignmentDO> comparator = switch (field) {
            case "created_at" -> Comparator.comparing(ReviewAssignmentDO::getCreatedAt,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            case "updated_at" -> Comparator.comparing(ReviewAssignmentDO::getUpdatedAt,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            case "submitted_at" -> Comparator.comparing(ReviewAssignmentDO::getSubmittedAt,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            case "status" -> Comparator.comparing(ReviewAssignmentDO::getStatus,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            default -> throw invalid("sort 只允许 created_at、updated_at、submitted_at、status");
        };
        rows.sort(descending ? comparator.reversed() : comparator);
    }

    private boolean canManage(Long editionId) {
        try {
            authorizationService.requireContestEventManageable(requireEdition(editionId));
            return true;
        } catch (BizException exception) {
            return false;
        }
    }

    @Override
    public ReviewVos.AssignmentCreateVO assign(
            ReviewDtos.AssignmentCreateRequest request, String key) {
        requireKey(key);
        Long editionId = parseId(request.getEditionId(), "edition_id");
        ContestEditionDO edition = managedEdition(editionId);
        List<NormalizedAssignmentItem> items = normalizeAssignments(request.getItems());
        Long userId = currentUserProvider.requireUserId();
        Map<String, Object> fp = Map.of("edition_id", editionId, "items", items);
        return execute(userId, "REVIEW_ASSIGNMENT_CREATE", key, fp,
                ReviewVos.AssignmentCreateVO.class,
                () -> transactionTemplate.execute(s ->
                        doAssign(edition, items, userId)));
    }

    private ReviewVos.AssignmentCreateVO doAssign(
            ContestEditionDO edition, List<NormalizedAssignmentItem> items, Long userId) {
        LocalDateTime now = now();
        if (edition.getWorkDeadline() == null || edition.getPublishStart() == null
                || edition.getReviewStart() == null
                || !edition.getWorkDeadline().isBefore(edition.getReviewStart())
                || !edition.getReviewStart().isBefore(edition.getPublishStart())
                || now.isBefore(edition.getWorkDeadline())
                || !now.isBefore(edition.getPublishStart()))
            throw conflict("作品截止、评审开始、公示开始必须完整且满足 work_deadline < review_start < publish_start，当前还必须处于分配窗口");
        EditionWorkConfigDO config = lockConfig(edition.getId());
        List<ReviewRubricDO> rubrics = rubricMapper.selectActiveByEditionForUpdate(edition.getId());
        validateRubricFreeze(rubrics);
        List<String> ids = new ArrayList<>();
        for (NormalizedAssignmentItem item : items) {
            WorkSubmissionDO submission = submissionMapper.selectByIdForUpdate(item.submissionId());
            if (submission == null || submission.getDeleted() != 0
                    || !submission.getEditionId().equals(edition.getId())
                    || submission.getStatus() != 1)
                throw conflict("只能为当前 SUBMITTED 作品分配评委");
            List<ReviewAssignmentDO> existing = assignmentMapper
                    .selectBySubmissionForUpdate(submission.getId());
            long effective = existing.stream().filter(r -> r.getStatus() != 4).count();
            if (effective == 0) {
                if (item.reviewerIds().size() < 2 || item.reviewerIds().size() > 3)
                    throw invalid("首次分配每件作品必须选择 2-3 名评委");
            } else if (item.reviewerIds().size() != 1 || effective + 1 > 3) {
                throw conflict("补分配只能增加 1 名评委，且最终不超过 3 名");
            }
            Set<Long> allowed = reviewerMapper.selectAvailable(
                            submission.getId(), null, 1000)
                    .stream().map(AvailableReviewerRow::reviewerId).collect(java.util.stream.Collectors.toSet());
            if (!allowed.containsAll(item.reviewerIds()))
                throw conflict("评委不存在、已授权或与队伍存在冲突");
            for (Long reviewerId : item.reviewerIds()) {
                ReviewAssignmentDO row = new ReviewAssignmentDO();
                row.setEditionId(edition.getId()); row.setSubmissionId(submission.getId());
                row.setReviewerId(reviewerId); row.setStatus(1);
                row.setCreatedAt(now); row.setCreatedBy(userId);
                row.setUpdatedAt(now); row.setUpdatedBy(userId);
                row.setDeleted(0); row.setVersion(0);
                try { assignmentMapper.insert(row); } catch (DuplicateKeyException e) {
                    throw conflict("同一作品和评委只能分配一次");
                }
                ids.add(String.valueOf(row.getId()));
            }
        }
        if (config.getRubricFrozenAt() == null) {
            int updated = configMapper.update(null, Wrappers.<EditionWorkConfigDO>lambdaUpdate()
                    .eq(EditionWorkConfigDO::getId, config.getId())
                    .isNull(EditionWorkConfigDO::getRubricFrozenAt)
                    .set(EditionWorkConfigDO::getRubricFrozenAt, now)
                    .set(EditionWorkConfigDO::getRubricVersion,
                            config.getRubricVersion() + 1)
                    .set(EditionWorkConfigDO::getUpdatedAt, now)
                    .set(EditionWorkConfigDO::getUpdatedBy, userId));
            if (updated != 1) throw conflict("评分维度已变化");
        }
        audit(userId, "REVIEW_ASSIGNMENT_CREATE", ids, edition.getId());
        return new ReviewVos.AssignmentCreateVO(ids, ids.size());
    }

    @Override
    public ReviewVos.AvailableReviewerPageVO availableReviewers(
            Long submissionId, String q, int size) {
        if (size < 1 || size > 100) throw invalid("size 必须在 1-100");
        WorkSubmissionDO submission = submissionMapper.selectById(submissionId);
        if (submission == null || submission.getStatus() != 1)
            throw notFound("作品不存在或不可分配");
        managedEdition(submission.getEditionId());
        String keyword = trim(q);
        if (keyword != null && keyword.length() > 100) throw invalid("q 不能超过 100 字符");
        return new ReviewVos.AvailableReviewerPageVO(
                reviewerMapper.selectAvailable(submissionId, keyword, size).stream()
                        .map(r -> new ReviewVos.AvailableReviewerVO(
                                String.valueOf(r.reviewerId()), r.reviewerName()))
                        .toList());
    }

    @Override
    public ReviewVos.CancelVO cancel(
            Long assignmentId, ReviewDtos.CancelRequest request, String key) {
        requireKey(key);
        requireVersion(request == null ? null : request.getVersion());
        text(request.getCancelReason(), "cancel_reason", 500);
        Long userId = currentUserProvider.requireUserId();
        return execute(userId, "REVIEW_ASSIGNMENT_CANCEL", key,
                Map.of("assignment_id", assignmentId, "version", request.getVersion(),
                        "cancel_reason", Objects.toString(request.getCancelReason(), "")),
                ReviewVos.CancelVO.class,
                () -> transactionTemplate.execute(s -> {
                    ReviewAssignmentDO row = assignmentMapper.selectByIdForUpdate(assignmentId);
                    if (row == null) throw notFound("评审任务不存在");
                    ContestEditionDO edition = managedEdition(row.getEditionId());
                    if (edition.getPublishStart() == null || !now().isBefore(edition.getPublishStart()))
                        throw conflict("公示开始后不能取消评审任务");
                    if (row.getStatus() == 4) return new ReviewVos.CancelVO(
                            String.valueOf(assignmentId), "CANCELLED", row.getVersion());
                    if (!Objects.equals(row.getVersion(), request.getVersion()))
                        throw conflict("评审任务版本冲突");
                    if (row.getStatus() != 1 && row.getStatus() != 2)
                        throw conflict("只有 PENDING 或 IN_PROGRESS 任务可以取消");
                    LocalDateTime now = now();
                    int updated = assignmentMapper.update(null,
                            Wrappers.<ReviewAssignmentDO>lambdaUpdate()
                                    .eq(ReviewAssignmentDO::getId, assignmentId)
                                    .eq(ReviewAssignmentDO::getVersion, request.getVersion())
                                    .set(ReviewAssignmentDO::getStatus, 4)
                                    .set(ReviewAssignmentDO::getCancelReason,
                                            text(request.getCancelReason(), "cancel_reason", 500))
                                    .set(ReviewAssignmentDO::getCancelledAt, now)
                                    .set(ReviewAssignmentDO::getCancelledBy, userId)
                                    .set(ReviewAssignmentDO::getUpdatedAt, now)
                                    .set(ReviewAssignmentDO::getUpdatedBy, userId)
                                    .set(ReviewAssignmentDO::getVersion, request.getVersion() + 1));
                    if (updated != 1) throw conflict("评审任务版本冲突");
                    audit(userId, "REVIEW_ASSIGNMENT_CANCEL", assignmentId, row.getEditionId());
                    return new ReviewVos.CancelVO(String.valueOf(assignmentId),
                            "CANCELLED", request.getVersion() + 1);
                }));
    }

    @Override
    public ReviewVos.BlindSubmissionVO blindSubmission(Long assignmentId) {
        ReviewAssignmentDO assignment = requireOwnedAssignment(assignmentId);
        WorkSubmissionDO submission = submissionMapper.selectById(assignment.getSubmissionId());
        if (submission == null || submission.getDeleted() != 0
                || submission.getStatus() != 1
                || !Objects.equals(submission.getEditionId(), assignment.getEditionId()))
            throw notFound("评审任务不存在");
        ContestEditionDO edition = requireEdition(assignment.getEditionId());
        List<ReviewRubricDO> dimensions = rubricMapper.selectActiveByEdition(edition.getId());
        List<ReviewScoreDO> scores = scoreMapper.selectActiveByAssignmentId(assignment.getId());
        List<ReviewVos.BlindMaterialVO> materials = blindMaterials(submission.getId());
        boolean canScore = scoreWindow(edition, now())
                && (assignment.getStatus() == PENDING || assignment.getStatus() == IN_PROGRESS);
        return new ReviewVos.BlindSubmissionVO(
                String.valueOf(assignment.getId()),
                STATUS.getOrDefault(assignment.getStatus(), "UNKNOWN"),
                String.valueOf(submission.getId()),
                submission.getVersionNo(),
                submission.getWorkTitle(),
                submission.getSummary(),
                submission.getTrackNameSnapshot(),
                submission.getTopicModeSnapshot(),
                submission.getSingleTopicTitleSnapshot(),
                submission.getSingleTopicDescriptionSnapshot(),
                submission.getTopicNameSnapshot(),
                submission.getTopicDescriptionSnapshot(),
                submission.getProjectName(),
                submission.getProjectDirection(),
                submission.getProjectDescription(),
                submission.getTechKeywords(),
                submission.getInnovationSummary(),
                materials,
                dimensions.stream().map(this::rubricVO).toList(),
                scores.stream().map(this::scoreVO).toList(),
                moneyOrNull(assignment.getTotalScore()),
                assignment.getComment(),
                assignment.getVersion(),
                editionMapper.selectContestNameByEditionId(edition.getId()),
                edition.getEditionName(),
                offset(edition.getReviewStart()),
                offset(edition.getPublishStart()),
                canScore,
                !canScore
        );
    }

    @Override
    public ReviewVos.ScoreSaveVO saveScores(
            Long assignmentId, ReviewDtos.ScoreSaveRequest request, String key) {
        requireKey(key);
        if (request == null) throw invalid("请求体不能为空");
        requireVersion(request.getVersion());
        List<NormalizedScore> scores = normalizeScores(request.getScores());
        String comment = optionalText(request.getComment(), "comment", 1000);
        ReviewAssignmentDO snapshot = requireOwnedAssignment(assignmentId);
        Long userId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("assignment_id", assignmentId);
        fingerprint.put("version", request.getVersion());
        fingerprint.put("comment", Objects.toString(comment, ""));
        fingerprint.put("scores", scores);
        return execute(userId, "REVIEW_SCORE_SAVE", key, fingerprint,
                ReviewVos.ScoreSaveVO.class,
                () -> transactionTemplate.execute(s -> doSaveScores(
                        assignmentId, snapshot.getEditionId(), scores, comment,
                        request.getVersion(), userId)));
    }

    private ReviewVos.ScoreSaveVO doSaveScores(
            Long assignmentId, Long editionId, List<NormalizedScore> requested,
            String comment, Integer expectedVersion, Long userId) {
        EditionWorkConfigDO config = lockConfig(editionId);
        if (config.getRubricFrozenAt() == null)
            throw conflict("评分维度尚未冻结");
        List<ReviewRubricDO> rubrics = rubricMapper.selectActiveByEditionForUpdate(editionId);
        Map<Long, ReviewRubricDO> rubricById = rubrics.stream()
                .collect(java.util.stream.Collectors.toMap(
                        ReviewRubricDO::getId, value -> value));
        ContestEditionDO edition = requireEdition(editionId);
        LocalDateTime now = now();
        requireScoreWindow(edition, now);
        WorkSubmissionDO submission = submissionMapper.selectByIdForUpdate(
                requireOwnedAssignment(assignmentId).getSubmissionId());
        if (submission == null || submission.getDeleted() != 0
                || submission.getStatus() != 1
                || !Objects.equals(submission.getEditionId(), editionId))
            throw notFound("评审任务不存在");
        ReviewAssignmentDO assignment = assignmentMapper.selectByIdForUpdate(assignmentId);
        requireWritableAssignment(assignment, userId, expectedVersion);
        if (requested.stream().anyMatch(item -> !rubricById.containsKey(item.rubricId())))
            throw invalid("评分维度不存在或已停用");
        List<ReviewScoreDO> existing = scoreMapper.selectAllByAssignmentIdForUpdate(assignmentId);
        Map<Long, ReviewScoreDO> existingByRubric = existing.stream()
                .collect(java.util.stream.Collectors.toMap(
                        ReviewScoreDO::getRubricId, value -> value));
        Set<Long> requestedRubricIds = requested.stream()
                .map(NormalizedScore::rubricId)
                .collect(java.util.stream.Collectors.toSet());
        for (ReviewScoreDO row : existing) {
            if (row.getDeleted() == 0 && !requestedRubricIds.contains(row.getRubricId()))
                softDeleteScore(row, userId, now);
        }
        for (NormalizedScore item : requested) {
            ReviewRubricDO rubric = rubricById.get(item.rubricId());
            writeScore(existingByRubric.get(item.rubricId()), assignmentId,
                    rubric, item, userId, now);
        }
        BigDecimal total = weightedTotal(requested, rubricById);
        int nextVersion = expectedVersion + 1;
        int updated = assignmentMapper.update(null,
                Wrappers.<ReviewAssignmentDO>lambdaUpdate()
                        .eq(ReviewAssignmentDO::getId, assignmentId)
                        .eq(ReviewAssignmentDO::getVersion, expectedVersion)
                        .set(ReviewAssignmentDO::getStatus, IN_PROGRESS)
                        .set(ReviewAssignmentDO::getTotalScore, total)
                        .set(ReviewAssignmentDO::getComment, comment)
                        .set(ReviewAssignmentDO::getUpdatedAt, now)
                        .set(ReviewAssignmentDO::getUpdatedBy, userId)
                        .set(ReviewAssignmentDO::getVersion, nextVersion));
        if (updated != 1) throw conflict("评审任务已变化");
        audit(userId, "REVIEW_SCORE_SAVE", assignmentId, editionId);
        return new ReviewVos.ScoreSaveVO(
                String.valueOf(assignmentId), money(total), "IN_PROGRESS", nextVersion);
    }

    @Override
    public ReviewVos.ReviewSubmitVO submitReview(
            Long assignmentId, ReviewDtos.ReviewSubmitRequest request, String key) {
        requireKey(key);
        if (request == null) throw invalid("请求体不能为空");
        requireVersion(request.getVersion());
        ReviewAssignmentDO snapshot = requireOwnedAssignment(assignmentId);
        Long userId = currentUserProvider.requireUserId();
        return execute(userId, "REVIEW_SCORE_SUBMIT", key,
                Map.of("assignment_id", assignmentId, "version", request.getVersion()),
                ReviewVos.ReviewSubmitVO.class,
                () -> transactionTemplate.execute(s -> doSubmitReview(
                        assignmentId, snapshot.getEditionId(), request.getVersion(), userId)));
    }

    private ReviewVos.ReviewSubmitVO doSubmitReview(
            Long assignmentId, Long editionId, Integer expectedVersion, Long userId) {
        lockConfig(editionId);
        List<ReviewRubricDO> rubrics = rubricMapper.selectActiveByEditionForUpdate(editionId);
        Map<Long, ReviewRubricDO> rubricById = rubrics.stream()
                .collect(java.util.stream.Collectors.toMap(
                        ReviewRubricDO::getId, value -> value));
        ContestEditionDO edition = requireEdition(editionId);
        LocalDateTime now = now();
        requireScoreWindow(edition, now);
        ReviewAssignmentDO snapshot = requireOwnedAssignment(assignmentId);
        WorkSubmissionDO submission = submissionMapper.selectByIdForUpdate(
                snapshot.getSubmissionId());
        if (submission == null || submission.getDeleted() != 0
                || submission.getStatus() != 1
                || !Objects.equals(submission.getEditionId(), editionId))
            throw notFound("评审任务不存在");
        ReviewAssignmentDO assignment = assignmentMapper.selectByIdForUpdate(assignmentId);
        requireWritableAssignment(assignment, userId, expectedVersion);
        List<ReviewScoreDO> activeScores = scoreMapper.selectActiveByAssignmentId(assignmentId);
        Map<Long, ReviewScoreDO> scoreByRubric = activeScores.stream()
                .collect(java.util.stream.Collectors.toMap(
                        ReviewScoreDO::getRubricId, value -> value));
        if (rubrics.isEmpty() || !scoreByRubric.keySet().containsAll(rubricById.keySet()))
            throw conflict("全部有效评分维度完成后才能提交");
        BigDecimal total = weightedTotalFromScores(activeScores, rubricById);
        int updated = assignmentMapper.update(null,
                Wrappers.<ReviewAssignmentDO>lambdaUpdate()
                        .eq(ReviewAssignmentDO::getId, assignmentId)
                        .eq(ReviewAssignmentDO::getVersion, expectedVersion)
                        .set(ReviewAssignmentDO::getStatus, SUBMITTED)
                        .set(ReviewAssignmentDO::getTotalScore, total)
                        .set(ReviewAssignmentDO::getSubmittedAt, now)
                        .set(ReviewAssignmentDO::getUpdatedAt, now)
                        .set(ReviewAssignmentDO::getUpdatedBy, userId)
                        .set(ReviewAssignmentDO::getVersion, expectedVersion + 1));
        if (updated != 1) throw conflict("评审任务已变化");
        audit(userId, "REVIEW_SCORE_SUBMIT", assignmentId, editionId);
        return new ReviewVos.ReviewSubmitVO(String.valueOf(assignmentId), "SUBMITTED");
    }

    @Override
    public ReviewVos.ReviewProgressPageVO reviewProgress(
            Long editionId, Long submissionId, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw invalid("page/size 参数非法");
        managedEdition(editionId);
        List<ReviewAssignmentDO> rows = assignmentMapper.selectByEdition(editionId).stream()
                .filter(row -> submissionId == null
                        || Objects.equals(row.getSubmissionId(), submissionId))
                .toList();
        Map<Long, List<ReviewAssignmentDO>> grouped = new LinkedHashMap<>();
        for (ReviewAssignmentDO row : rows)
            grouped.computeIfAbsent(row.getSubmissionId(), ignored -> new ArrayList<>()).add(row);
        Set<Long> ids = grouped.keySet();
        Map<Long, WorkSubmissionDO> submissions = ids.isEmpty()
                ? Map.of()
                : submissionMapper.selectBatchIds(ids).stream()
                .collect(java.util.stream.Collectors.toMap(
                        WorkSubmissionDO::getId, value -> value));
        List<ReviewVos.SubmissionProgressVO> progress = grouped.entrySet().stream()
                .map(entry -> progressVO(entry.getKey(), entry.getValue(),
                        submissions.get(entry.getKey())))
                .toList();
        int from = Math.min((page - 1) * size, progress.size());
        int to = Math.min(from + size, progress.size());
        return new ReviewVos.ReviewProgressPageVO(
                progress.subList(from, to), progress.size(), page, size,
                to < progress.size());
    }

    private ReviewVos.SubmissionProgressVO progressVO(
            Long submissionId, List<ReviewAssignmentDO> assignments,
            WorkSubmissionDO submission) {
        long effective = assignments.stream().filter(row -> row.getStatus() != CANCELLED).count();
        long submitted = assignments.stream().filter(row -> row.getStatus() == SUBMITTED).count();
        long cancelled = assignments.stream().filter(row -> row.getStatus() == CANCELLED).count();
        boolean released = effective >= 2 && effective <= 3 && effective == submitted;
        String average = null;
        List<ReviewVos.AssignmentResultVO> results = null;
        if (released) {
            List<ReviewAssignmentDO> submittedRows = assignments.stream()
                    .filter(row -> row.getStatus() == SUBMITTED)
                    .toList();
            BigDecimal total = submittedRows.stream()
                    .map(ReviewAssignmentDO::getTotalScore)
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (!submittedRows.isEmpty())
                average = total.divide(
                        BigDecimal.valueOf(submittedRows.size()), 2, RoundingMode.HALF_UP)
                        .toPlainString();
            results = submittedRows.stream()
                    .map(row -> new ReviewVos.AssignmentResultVO(
                            String.valueOf(row.getId()), String.valueOf(row.getReviewerId()),
                            "SUBMITTED", money(row.getTotalScore()),
                            scoreMapper.selectActiveByAssignmentId(row.getId()).stream()
                                    .map(this::scoreVO).toList()))
                    .toList();
        }
        return new ReviewVos.SubmissionProgressVO(
                String.valueOf(submissionId),
                submission == null ? null : submission.getWorkTitle(),
                effective, submitted, cancelled, released, average, results);
    }

    private ReviewAssignmentDO requireOwnedAssignment(Long assignmentId) {
        ReviewAssignmentDO assignment = assignmentId == null
                ? null : assignmentMapper.selectById(assignmentId);
        Long userId = currentUserProvider.requireUserId();
        if (assignment == null || assignment.getDeleted() != 0
                || assignment.getStatus() == CANCELLED
                || !Objects.equals(assignment.getReviewerId(), userId))
            throw notFound("评审任务不存在");
        return assignment;
    }

    private void requireWritableAssignment(
            ReviewAssignmentDO assignment, Long userId, Integer expectedVersion) {
        if (assignment == null || assignment.getDeleted() != 0
                || assignment.getStatus() == CANCELLED
                || !Objects.equals(assignment.getReviewerId(), userId))
            throw notFound("评审任务不存在");
        if (!Objects.equals(assignment.getVersion(), expectedVersion))
            throw conflict("评审任务版本冲突");
        if (assignment.getStatus() != PENDING && assignment.getStatus() != IN_PROGRESS)
            throw conflict("当前评审任务不可修改");
    }

    private void requireScoreWindow(ContestEditionDO edition, LocalDateTime now) {
        if (!scoreWindow(edition, now))
            throw conflict("当前不在评分写入窗口");
    }

    private boolean scoreWindow(ContestEditionDO edition, LocalDateTime now) {
        return edition.getReviewStart() != null
                && edition.getPublishStart() != null
                && !now.isBefore(edition.getReviewStart())
                && now.isBefore(edition.getPublishStart());
    }

    private List<ReviewVos.BlindMaterialVO> blindMaterials(Long submissionId) {
        List<ReviewVos.BlindMaterialVO> result = new ArrayList<>();
        for (WorkSubmissionMaterialDO material
                : submissionMaterialMapper.selectBySubmissionId(submissionId)) {
            if (!BLIND_REVIEW.equals(material.getVisibilitySnapshot())) continue;
            List<WorkFileDO> links = workFileMapper
                    .selectBySubmissionMaterialId(material.getId());
            Set<Long> fileIds = links.stream().map(WorkFileDO::getFileId)
                    .collect(java.util.stream.Collectors.toSet());
            Map<Long, FileDO> files = fileIds.isEmpty()
                    ? Map.of()
                    : fileMapper.selectBatchIds(fileIds).stream()
                    .filter(file -> file.getDeleted() == 0)
                    .collect(java.util.stream.Collectors.toMap(FileDO::getId, value -> value));
            List<ReviewVos.BlindFileVO> visibleFiles = links.stream()
                    .map(link -> {
                        FileDO file = files.get(link.getFileId());
                        if (file == null) return null;
                        return new ReviewVos.BlindFileVO(
                                String.valueOf(file.getId()), file.getMimeType(),
                                file.getFileSize() == null ? 0L : file.getFileSize(),
                                link.getSortNo());
                    })
                    .filter(Objects::nonNull)
                    .toList();
            result.add(new ReviewVos.BlindMaterialVO(
                    String.valueOf(material.getId()), material.getMaterialNameSnapshot(),
                    material.getMaterialTypeSnapshot(), material.getSortNoSnapshot(),
                    material.getUrlValue(), visibleFiles));
        }
        return result;
    }

    private List<NormalizedScore> normalizeScores(List<ReviewDtos.ScoreItem> items) {
        if (items == null || items.size() > 10) throw invalid("scores 必须为 0-10 项");
        Map<Long, NormalizedScore> normalized = new TreeMap<>();
        for (ReviewDtos.ScoreItem item : items) {
            if (item == null) throw invalid("scores 项不能为空");
            Long rubricId = parseId(item.getRubricId(), "rubric_id");
            BigDecimal value = score(item.getScore());
            String comment = optionalText(item.getComment(), "comment", 500);
            if (normalized.putIfAbsent(
                    rubricId, new NormalizedScore(rubricId, value, comment)) != null)
                throw invalid("scores 中 rubric_id 不能重复");
        }
        return List.copyOf(normalized.values());
    }

    private void writeScore(
            ReviewScoreDO existing, Long assignmentId, ReviewRubricDO rubric,
            NormalizedScore item, Long userId, LocalDateTime now) {
        if (existing == null) {
            ReviewScoreDO row = new ReviewScoreDO();
            row.setAssignmentId(assignmentId);
            row.setRubricId(rubric.getId());
            row.setDimensionName(rubric.getDimensionName());
            row.setWeight(rubric.getWeight());
            row.setScore(item.score());
            row.setComment(item.comment());
            row.setCreatedAt(now);
            row.setCreatedBy(userId);
            row.setUpdatedAt(now);
            row.setUpdatedBy(userId);
            row.setDeleted(0);
            row.setVersion(0);
            scoreMapper.insert(row);
            return;
        }
        int version = existing.getVersion() == null ? 0 : existing.getVersion();
        int updated = scoreMapper.updateSnapshot(
                existing.getId(), version, rubric.getDimensionName(), rubric.getWeight(),
                item.score(), item.comment(), now, userId);
        if (updated != 1) throw conflict("评分已变化");
    }

    private void softDeleteScore(ReviewScoreDO row, Long userId, LocalDateTime now) {
        int version = row.getVersion() == null ? 0 : row.getVersion();
        int updated = scoreMapper.softDelete(row.getId(), version, now, userId);
        if (updated != 1) throw conflict("评分已变化");
    }

    private BigDecimal weightedTotal(
            List<NormalizedScore> scores, Map<Long, ReviewRubricDO> rubrics) {
        return scores.stream()
                .map(item -> item.score().multiply(
                        rubrics.get(item.rubricId()).getWeight()))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(new BigDecimal("100.00"), 2, RoundingMode.HALF_UP);
    }

    private BigDecimal weightedTotalFromScores(
            List<ReviewScoreDO> scores, Map<Long, ReviewRubricDO> rubrics) {
        return scores.stream()
                .filter(score -> rubrics.containsKey(score.getRubricId()))
                .map(score -> score.getScore().multiply(score.getWeight()))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(new BigDecimal("100.00"), 2, RoundingMode.HALF_UP);
    }

    private ReviewVos.ScoreVO scoreVO(ReviewScoreDO score) {
        return new ReviewVos.ScoreVO(
                String.valueOf(score.getRubricId()), money(score.getScore()),
                score.getComment());
    }

    private String money(BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private String moneyOrNull(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private BigDecimal score(BigDecimal value) {
        try {
            BigDecimal normalized = value.setScale(2, RoundingMode.UNNECESSARY);
            if (normalized.compareTo(BigDecimal.ZERO) < 0
                    || normalized.compareTo(new BigDecimal("100.00")) > 0)
                throw new ArithmeticException();
            return normalized;
        } catch (Exception exception) {
            throw invalid("score 必须为 0.00-100.00 的两位小数");
        }
    }

    private String optionalText(String value, String field, int max) {
        String normalized = trim(value);
        if (normalized != null && normalized.length() > max)
            throw invalid(field + " 长度非法");
        return normalized;
    }

    private void requireRubricRead(Long editionId) {
        Long userId = currentUserProvider.requireUserId();
        AuthorizationSnapshot snapshot = snapshotService.loadRequired(userId);
        ContestEditionDO edition = requireEdition(editionId);
        if (snapshot.roleCodes() != null
                && snapshot.roleCodes().stream().anyMatch(ADMIN_ROLES::contains)) {
            try { authorizationService.requireContestEventManageable(edition); return; }
            catch (BizException ignored) { }
        }
        boolean assigned = assignmentMapper.selectByReviewer(userId).stream()
                .anyMatch(r -> r.getEditionId().equals(editionId));
        if (!assigned) throw new BizException(ErrorCode.DATA_FORBIDDEN.getCode(), "无权查看评分维度");
    }

    private ContestEditionDO managedEdition(Long id) {
        ContestEditionDO edition = requireEdition(id);
        authorizationService.requireContestEventManageable(edition);
        return edition;
    }
    private ContestEditionDO requireEdition(Long id) {
        ContestEditionDO e = id == null ? null : editionMapper.selectById(id);
        if (e == null) throw notFound("届次不存在");
        return e;
    }
    private EditionWorkConfigDO lockConfig(Long editionId) {
        EditionWorkConfigDO c = configMapper.selectByEditionIdForUpdate(editionId);
        if (c == null) throw conflict("评分维度配置不存在");
        return c;
    }
    private void requireUnfrozen(EditionWorkConfigDO c) {
        if (c.getRubricFrozenAt() != null) throw conflict("评分维度已冻结");
    }
    private int bumpRubricVersion(EditionWorkConfigDO c, Long userId, LocalDateTime now) {
        int version = c.getRubricVersion() + 1;
        if (configMapper.update(null, Wrappers.<EditionWorkConfigDO>lambdaUpdate()
                .eq(EditionWorkConfigDO::getId, c.getId())
                .eq(EditionWorkConfigDO::getRubricVersion, c.getRubricVersion())
                .set(EditionWorkConfigDO::getRubricVersion, version)
                .set(EditionWorkConfigDO::getUpdatedAt, now)
                .set(EditionWorkConfigDO::getUpdatedBy, userId)) != 1)
            throw conflict("评分维度配置已变化");
        return version;
    }
    private void validateRubricFreeze(List<ReviewRubricDO> rows) {
        if (rows.isEmpty() || rows.size() > 10)
            throw conflict("分配前必须配置 1-10 个评分维度");
        BigDecimal total = rows.stream().map(ReviewRubricDO::getWeight)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(new BigDecimal("100.00")) != 0)
            throw conflict("冻结评分维度时权重合计必须为 100.00");
    }
    private List<NormalizedAssignmentItem> normalizeAssignments(
            List<ReviewDtos.AssignmentItem> items) {
        if (items == null || items.isEmpty() || items.size() > 100)
            throw invalid("items 必须为 1-100 件作品");
        Set<Long> submissions = new HashSet<>();
        List<NormalizedAssignmentItem> result = new ArrayList<>();
        for (ReviewDtos.AssignmentItem item : items) {
            if (item == null) throw invalid("items 项不能为空");
            Long sid = parseId(item.getSubmissionId(), "submission_id");
            if (!submissions.add(sid)) throw invalid("items 中 submission_id 不能重复");
            Set<Long> reviewerIds = new LinkedHashSet<>();
            if (item.getReviewerIds() == null) throw invalid("reviewer_ids 不能为空");
            for (String value : item.getReviewerIds())
                if (!reviewerIds.add(parseId(value, "reviewer_id")))
                    throw invalid("reviewer_ids 不能重复");
            if (reviewerIds.size() < 1 || reviewerIds.size() > 3)
                throw invalid("每件作品 reviewer_ids 必须为 1-3 个");
            result.add(new NormalizedAssignmentItem(sid, List.copyOf(reviewerIds)));
        }
        return List.copyOf(result);
    }
    private ReviewRubricDO requireRubric(Long id) {
        ReviewRubricDO r = id == null ? null : rubricMapper.selectById(id);
        if (r == null) throw notFound("评分维度不存在");
        return r;
    }
    private ReviewVos.RubricVO rubricVO(ReviewRubricDO r) {
        return new ReviewVos.RubricVO(String.valueOf(r.getId()), r.getDimensionName(),
                r.getWeight().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
                r.getScoreRange(), r.getDescription(), r.getSortNo(), r.getVersion());
    }
    private ReviewVos.AssignmentItemVO assignmentVO(ReviewAssignmentDO r) {
        WorkSubmissionDO submission = submissionMapper.selectById(r.getSubmissionId());
        ContestEditionDO edition = editionMapper.selectById(r.getEditionId());
        List<ReviewRubricDO> rubrics = rubricMapper.selectActiveByEdition(r.getEditionId());
        List<ReviewScoreDO> scores = scoreMapper.selectActiveByAssignmentId(r.getId());
        int totalDimensions = rubrics == null ? 0 : rubrics.size();
        int completedDimensions = scores == null ? 0 : scores.size();
        return new ReviewVos.AssignmentItemVO(String.valueOf(r.getId()),
                String.valueOf(r.getSubmissionId()), String.valueOf(r.getReviewerId()),
                STATUS.getOrDefault(r.getStatus(), "UNKNOWN"),
                r.getTotalScore() == null ? null : r.getTotalScore().setScale(2).toPlainString(),
                r.getSubmittedAt() == null ? null : r.getSubmittedAt().atOffset(OFFSET),
                r.getVersion(),
                edition == null ? null : editionMapper.selectContestNameByEditionId(r.getEditionId()),
                edition == null ? null : edition.getEditionName(),
                submission == null ? null : submission.getWorkTitle(),
                completedDimensions,
                totalDimensions,
                edition == null ? null : offset(edition.getReviewStart()),
                edition == null ? null : offset(edition.getPublishStart()));
    }

    private OffsetDateTime offset(LocalDateTime value) {
        return value == null ? null : value.atOffset(OFFSET);
    }
    private Map.Entry<Integer, String> parseStatus(String status) {
        for (var e : STATUS.entrySet()) if (e.getValue().equalsIgnoreCase(status)) return e;
        throw invalid("status 参数非法");
    }
    private BigDecimal weight(String value) {
        try {
            BigDecimal w = new BigDecimal(value).setScale(2, RoundingMode.UNNECESSARY);
            if (w.compareTo(new BigDecimal("0.01")) < 0
                    || w.compareTo(new BigDecimal("100.00")) > 0) throw new NumberFormatException();
            return w;
        } catch (Exception e) { throw invalid("weight 必须为 0.01-100.00 的两位小数"); }
    }
    private String text(String value, String field, int max) {
        String v = trim(value);
        if (v == null || v.length() > max) throw invalid(field + " 长度非法");
        return v;
    }
    private String trim(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private Long parseId(String value, String field) {
        try { Long id = Long.valueOf(value); if (id <= 0) throw new NumberFormatException(); return id; }
        catch (Exception e) { throw invalid(field + " 必须为正整数"); }
    }
    private void requireKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64)
            throw invalid("Idempotency-Key 必须为 1-64 位");
    }
    private void requireVersion(Integer version) {
        if (version == null || version < 0) throw invalid("version 必须为非负整数");
    }
    private LocalDateTime now() { return LocalDateTime.now(clock.withZone(ZONE)); }
    private <T> T execute(Long userId, String operation, String key, Object fp,
                          Class<T> type, Supplier<T> action) {
        return idempotencyService.execute(
                new IdempotencyScope(IdempotencyScope.PrincipalType.USER, String.valueOf(userId)),
                operation, key, fp, TTL, type, action);
    }
    private void audit(Long userId, String op, Object target, Long editionId) {
        auditService.record(userId, op, Map.of(
                "edition_id", String.valueOf(editionId), "target", target));
    }
    private BizException invalid(String m) { return new BizException(ErrorCode.INVALID_PARAM.getCode(), m); }
    private BizException conflict(String m) { return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), m); }
    private BizException notFound(String m) { return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), m); }
    private record NormalizedAssignmentItem(Long submissionId, List<Long> reviewerIds) {}
    private record NormalizedScore(Long rubricId, BigDecimal score, String comment) {}
}
