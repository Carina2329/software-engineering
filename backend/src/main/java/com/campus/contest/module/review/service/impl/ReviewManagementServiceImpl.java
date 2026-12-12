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
import com.campus.contest.module.review.mapper.AvailableReviewerMapper;
import com.campus.contest.module.review.mapper.AvailableReviewerRow;
import com.campus.contest.module.review.mapper.ReviewAssignmentMapper;
import com.campus.contest.module.review.mapper.ReviewRubricMapper;
import com.campus.contest.module.review.service.ReviewManagementService;
import com.campus.contest.module.review.vo.ReviewVos;
import com.campus.contest.module.system.dto.AuthorizationSnapshot;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import com.campus.contest.module.work.entity.WorkSubmissionDO;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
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

    private final ReviewRubricMapper rubricMapper;
    private final ReviewAssignmentMapper assignmentMapper;
    private final AvailableReviewerMapper reviewerMapper;
    private final EditionWorkConfigMapper configMapper;
    private final ContestEditionMapper editionMapper;
    private final WorkSubmissionMapper submissionMapper;
    private final ContestAuthorizationService authorizationService;
    private final AuthorizationSnapshotService snapshotService;
    private final CurrentUserProvider currentUserProvider;
    private final IdempotencyService idempotencyService;
    private final ContestAuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Override
    public List<ReviewVos.RubricVO> listRubrics(Long editionId) {
        requireRubricRead(editionId);
        return rubricMapper.selectActiveByEdition(editionId).stream().map(this::rubricVO).toList();
    }

    @Override
    public ReviewVos.RubricVersionVO createRubric(
            Long editionId, ReviewDtos.RubricCreateRequest request, String key) {
        requireKey(key);
        ContestEditionDO edition = managedEdition(editionId);
        Long userId = currentUserProvider.requireUserId();
        BigDecimal weight = weight(request.getWeight());
        String name = text(request.getDimensionName(), "dimension_name", 100);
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
                : text(request.getDimensionName(), "dimension_name", 100);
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
                .filter(r -> editionId == null || r.getEditionId().equals(editionId))
                .filter(r -> reviewerId == null || r.getReviewerId().equals(reviewerId))
                .filter(r -> statusValue == null || r.getStatus().equals(statusValue))
                .filter(r -> admin || r.getReviewerId().equals(userId))
                .toList());
        applyAssignmentSort(filtered, sort);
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
        return new ReviewVos.AssignmentItemVO(String.valueOf(r.getId()),
                String.valueOf(r.getSubmissionId()), String.valueOf(r.getReviewerId()),
                STATUS.getOrDefault(r.getStatus(), "UNKNOWN"),
                r.getTotalScore() == null ? null : r.getTotalScore().setScale(2).toPlainString(),
                r.getSubmittedAt() == null ? null : r.getSubmittedAt().atOffset(OFFSET),
                r.getVersion());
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
}
