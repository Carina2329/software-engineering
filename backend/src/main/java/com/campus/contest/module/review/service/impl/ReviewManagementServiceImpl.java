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

/**
 * 作品盲评与评分管理的核心业务实现（罗同学负责的作品评审主线）。
 *
 * <p><b>它负责哪条业务链：</b>管理员配置评分维度 → 给正式作品分配评委并冻结维度 →
 * 评委只读盲评作品、保存评分、确认提交 → 管理员查看评审进度和达标的平均分。</p>
 *
 * <p><b>四个必须守住的口径：</b></p>
 * <ol>
 *   <li><b>维度冻结：</b>首次分配评委时把评分维度和权重冻结；冻结后任何维度增删改都被拒绝，
 *       保证所有评委打的是同一张表，也保证总分可比较；</li>
 *   <li><b>评委人数：</b>每件作品首次必须分配 2～3 名，之后最多补 1 名且有效评委总数不超过 3；
 *       同一作品同一评委不能重复，存在利益冲突或未授权的人不能进入候选；</li>
 *   <li><b>有效 vs 取消：</b>CANCELLED 的任务不算有效评委，不进平均分分母、不补 0；
 *       只有 {@code 2 <= effective <= 3 && submitted == effective} 才释放总分和平均分；</li>
 *   <li><b>保存即覆盖：</b>一次保存代表评委当前的完整评分表，请求里没出现的维度视为清空，
 *       全部当前有效维度都已保存后才能确认提交。</li>
 * </ol>
 *
 * <p><b>一致性与精度：</b>写操作把数据库事务、幂等记录、审计放在同一事务模板中；
 * 配置行、评分维度、作品和评审任务按统一顺序加行锁，版本号做乐观锁防旧页面覆盖。
 * 加权总分全程用 {@link BigDecimal}，除以 100 后按 HALF_UP 保留两位小数，
 * 不使用 double 以规避二进制小数误差。</p>
 *
 * <p><b>调用关系：</b>Controller → 本服务 → ReviewRubric/Assignment/Score Mapper、
 * 作品配置/提交材料 Mapper、权限与幂等服务、审计服务。控制器只做协议适配，
 * 权限、状态、事务和业务口径都在这里统一判定。</p>
 */
@Service
@RequiredArgsConstructor
public class ReviewManagementServiceImpl implements ReviewManagementService {
    /** 业务时间统一按北京时间解释，避免服务器时区不同导致截止边界漂移。 */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** 返回给前端的时间是带 +08:00 偏移的 OffsetDateTime，不是无时区的 LocalDateTime。 */
    private static final ZoneOffset OFFSET = ZoneOffset.ofHours(8);
    /** 幂等记录保留 24 小时；同一用户、同一操作、同一幂等键在窗口内复用首次结果。 */
    private static final Duration TTL = Duration.ofHours(24);
    /** 可进入管理端角色的角色编码；仍须继续校验赛事管理范围，单有角色不够。 */
    private static final Set<String> ADMIN_ROLES = Set.of(
            "ADMIN", "SCHOOL_ADMIN", "PROVINCE_ADMIN",
            "NATIONAL_ADMIN", "EVENT_MANAGER"
    );
    /** 数据库用 1/2/3/4 存状态，接口用稳定英文枚举名；4 是取消，永远不计有效评委。 */
    private static final Map<Integer, String> STATUS = Map.of(
            1, "PENDING", 2, "IN_PROGRESS", 3, "SUBMITTED", 4, "CANCELLED"
    );
    private static final int PENDING = 1;
    private static final int IN_PROGRESS = 2;
    private static final int SUBMITTED = 3;
    private static final int CANCELLED = 4;
    /** 盲评可见性快照值：只有该快照值的材料才可能给评委看。 */
    private static final String BLIND_REVIEW = "BLIND_REVIEW";

    /** 评分维度表的增删改查；冻结状态和版本保存在作品配置表。 */
    private final ReviewRubricMapper rubricMapper;
    /** 评审任务：谁被分配给哪件作品、当前状态、总分和版本。 */
    private final ReviewAssignmentMapper assignmentMapper;
    /** 每个任务下各维度的评分明细。 */
    private final ReviewScoreMapper scoreMapper;
    /** 查询“未被取消、无冲突且合法授权”的可分配评委候选。 */
    private final AvailableReviewerMapper reviewerMapper;
    /** 届次作品配置（含 rubric_version/rubric_frozen_at）；修改维度或分配时加锁。 */
    private final EditionWorkConfigMapper configMapper;
    /** 届次时间窗、名称及所属赛事信息。 */
    private final ContestEditionMapper editionMapper;
    /** 正式作品及其材料快照，用于判断能否评审、展示盲评内容。 */
    private final WorkSubmissionMapper submissionMapper;
    /** 材料快照定义：名称、类型、排序及可见范围。 */
    private final WorkSubmissionMaterialMapper submissionMaterialMapper;
    /** 材料与文件的关联；本服务按 submissionMaterialId 找新链路文件。 */
    private final WorkFileMapper workFileMapper;
    /** 原始文件元数据；给盲评评委返回文件 ID、MIME、大小，不返回真实文件名。 */
    private final FileMapper fileMapper;
    /** 赛事管理范围校验：管理员只能操作自己管理范围内的届次。 */
    private final ContestAuthorizationService authorizationService;
    /** 当前用户角色/数据范围快照，用于区分管理员与普通评委视角。 */
    private final AuthorizationSnapshotService snapshotService;
    /** 取当前登录用户 ID；未登录由公共认证层拒绝。 */
    private final CurrentUserProvider currentUserProvider;
    /** 幂等服务：同一幂等键只执行一次，并在 24 小时内返回相同结果。 */
    private final IdempotencyService idempotencyService;
    /** 关键写操作的审计服务；与业务写在同一事务中。 */
    private final ContestAuditService auditService;
    /** 编程式事务模板：幂等 action 内再开启事务，业务失败时连同幂等/审计一起回滚。 */
    private final TransactionTemplate transactionTemplate;
    /** 可注入的时钟，生产走系统时钟，测试可固定时间验证截止等边界。 */
    private final Clock clock;

    /**
     * 查询某届次当前有效的评分维度和冻结信息。
     * 管理员须有该届次管理范围；被分配的评委也可读取，保证盲评页能展示评分表。
     * 未配置时返回版本 0、冻结时间 null 和空列表，而不是报错。
     */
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

    /**
     * 新建评分维度（管理员）。
     *
     * <p>输入：届次、维度名、权重（0.01～100.00 两位小数）、排序号、说明、幂等键。
     * 先做权限、参数与幂等指纹，再在事务内锁配置和维度行；名称/排序不可重复、最多 10 个、
     * 已冻结则拒绝。成功后递增配置版本并写审计，返回新维度 ID、维度版本 0、配置版本。</p>
     */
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

    /**
     * 新建维度的“事务内核心步骤”；外层 {@link #createRubric} 已处理参数和幂等。
     * 锁配置→确认未冻结→锁现役维度→检查上限/重名/排序→插入→抬配置版本→审计。
     */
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
        // 新建维度固定百分制；weight 是“占总评多少百分比”，不是该维度满分。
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

    /**
     * 修改评分维度（管理员，局部更新语义：字段为 null 保持原值）。
     * 版本乐观锁防旧页面覆盖；冻结后拒绝；重名/排序冲突要排除“自己”再比较。
     * 修改只影响之后读取的评分表，已分配给评委时维度已冻结，因此不会偷换评分标准。
     */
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

    /** 修改维度的事务体：锁配置和维度，合并局部字段，按 (id, version) 条件更新并抬配置版本。 */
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

    /**
     * 逻辑删除评分维度（管理员）；这里传的是“维度配置版本”，不是单个维度版本。
     * 不允许删到 0 个维度；冻结后、配置版本过期都拒绝。删除采用软删并递增版本，便于追溯。
     */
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
                    // 至少要保留一个评分维度，否则评委没有任何可打的分数。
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

    /**
     * 分页查询评审任务列表（管理员看管辖范围，评委只看自己的非取消任务）。
     *
     * <p>普通评委即使伪造 reviewerId 查别人也会被 DATA_FORBIDDEN 拒绝；管理端先按赛事管理范围过滤，
     * 再按届次/评委/状态筛选。排序字段只允许白名单，分页在内存完成并返回 hasMore。</p>
     */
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
        // 过滤顺序体现数据权限：管理员也要逐届次判范围；评委端的 CANCELLED 记录直接隐藏。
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

    /** 管理端/显式排序的白名单实现；前缀 "-" 表示降序，未知字段直接报参数错误。 */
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

    /** 判断当前管理员是否可管理该届次；任何权限异常都按“不可管理”过滤掉，不向外泄露。 */
    private boolean canManage(Long editionId) {
        try {
            authorizationService.requireContestEventManageable(requireEdition(editionId));
            return true;
        } catch (BizException exception) {
            return false;
        }
    }

    /**
     * 批量给作品分配评委（管理员，幂等）。
     * items 每项是一件正式作品及其评委 ID 列表；请求内作品、同一作品的评委均不可重复。
     * 真正的窗口、人数、冲突、冻结和落库规则在 {@link #doAssign} 中一次性校验。
     */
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

    /**
     * 分配评委的事务核心。
     *
     * <p><b>时间窗：</b>必须满足 work_deadline &lt; review_start &lt; publish_start，
     * 且当前处于 [work_deadline, publish_start)——作品已截止、尚未公示，管理员才可分配。</p>
     *
     * <p><b>作品与人数：</b>只允许本赛事、未删除、status=1 的正式作品。首次有效任务为 0 时必须
     * 一次选 2～3 人；已有有效任务时每次只能补 1 人，补后有效总数不超过 3。CANCELLED 不算有效，
     * 所以有人被取消后可以补人，但历史取消记录仍保留用于审计。</p>
     *
     * <p><b>冲突与冻结：</b>候选人必须来自 AvailableReviewerMapper 的可用集合（存在、角色合法、
     * 未与参赛队存在回避冲突等）。第一次成功分配时顺带冻结评分维度，此后权重不可再改。</p>
     */
    private ReviewVos.AssignmentCreateVO doAssign(
            ContestEditionDO edition, List<NormalizedAssignmentItem> items, Long userId) {
        LocalDateTime now = now();
        // 三个时间缺一不可且严格递增；等号不满足严格“之前”，同样拒绝。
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
            // 对作品加行锁后再看已有任务，避免两个管理员同时补分配导致最终超过 3 人。
            List<ReviewAssignmentDO> existing = assignmentMapper
                    .selectBySubmissionForUpdate(submission.getId());
            long effective = existing.stream().filter(r -> r.getStatus() != 4).count();
            if (effective == 0) {
                if (item.reviewerIds().size() < 2 || item.reviewerIds().size() > 3)
                    throw invalid("首次分配每件作品必须选择 2-3 名评委");
            } else if (item.reviewerIds().size() != 1 || effective + 1 > 3) {
                throw conflict("补分配只能增加 1 名评委，且最终不超过 3 名");
            }
            // 不只信前端传来的 reviewer_id：服务端重新查可用候选人全集并做包含校验。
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
        // 首次成功分配即冻结；条件里 isNull 防并发重复冻结，版本号同步递增。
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

    /**
     * 查询某件正式作品当前可分配的评委候选（供管理端选择）。
     * 仅本赛事管理员可用；q 是可选的姓名关键字（最长 100），size 限制 1～100。
     * 候选过滤逻辑（冲突回避、角色资格等）由 AvailableReviewerMapper 的 SQL 统一完成。
     */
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

    /**
     * 取消一条评审任务（管理员，幂等，版本乐观锁）。
     *
     * <p>只在公示开始前允许；已完成 SUBMITTED 的任务不可取消，已取消的重复请求直接返回当前结果。
     * 取消是逻辑状态 CANCELLED，不物理删除评分/任务：它不再计入有效人数和平均分分母，
     * 但保留取消原因、操作人和时间供答辩/审计解释。</p>
     */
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
                    // 公示开始后结果对外可见，再抽走评委会影响成绩公信力，因此关闭取消。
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

    /**
     * 读取当前评委自己的盲评任务详情。
     *
     * <p><b>谁能看：</b>{@link #requireOwnedAssignment} 同时校验任务存在、未删除、未取消、
     * reviewer_id 等于当前登录人；换 URL 猜别人的 assignmentId 也只会得到 404。</p>
     *
     * <p><b>盲评最小披露：</b>只返回作品业务内容、材料快照和 BLIND_REVIEW 附件元数据；
     * 不查询作者、学校、队伍成员、指导教师和原始文件名。附件仅给 fileId、MIME、大小、排序，
     * 真正下载时再由 FileAccessGuard 二次鉴权并生成匿名文件名。</p>
     *
     * <p><b>可写标志：</b>canScore 必须同时满足处于评分时间窗且任务为 PENDING/IN_PROGRESS；
     * readOnly 是它的反值，前端据此禁用保存/确认，服务端保存时仍会重新校验。</p>
     */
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
        // 可评分不是只看页面状态：时间窗 + 任务状态都在服务端当场计算。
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

    /**
     * 保存当前评委的评分草稿（幂等，覆盖语义）。
     *
     * <p>输入 scores 是“此刻完整评分表”，不是增量补丁：同一维度重复提交报错；请求中缺席的
     * 旧评分会被软删除，评论也可整体更新为 null/新文本。保存后任务进入 IN_PROGRESS，
     * 但此时还不释放结果给管理员计算平均分。</p>
     */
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

    /**
     * 保存评分的事务核心：锁配置和维度 → 校验已冻结且仍在评分窗 → 锁作品与任务 →
     * 检查归属/版本/状态 → 缺席维度软删、出现维度新增或更新 → 重算加权总分 → 抬任务版本 → 审计。
     *
     * <p>总分按本次请求的完整集合计算，因此清空某维度后总分也同步下降；
     * 任何一项更新失败都会回滚整张评分表，不会留下“只保存了一半”的状态。</p>
     */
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
        // 覆盖语义：旧的启用评分如果这次没出现，视为评委清空该维度，做软删除而非物理删除。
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
        // 用旧版本作为 UPDATE 条件；并发第二次保存会 updated=0 并回滚，避免静默覆盖。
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

    /**
     * 确认提交评审（评委本人，幂等）。
     * 提交后任务状态固定为 SUBMITTED，不能再保存或修改；必须在评分窗口内且全部有效维度都有分。
     */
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

    /**
     * 提交确认的事务核心：重新锁配置、维度、作品、任务，校验评分时间窗与任务版本，
     * 读取当前启用评分并确认覆盖全部启用维度。总分由已落库评分重算，不信任前端传来的合计；
     * 最后写 SUBMITTED/submitted_at 并审计。数据缺失或不一致会阻断提交。
     */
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
        // 必须至少一个维度，且每个当前启用维度都已保存；不能用“提交时缺的算 0 分”代替。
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

    /**
     * 管理端评审进度分页（仅可管理该届次的管理员）。
     * 按作品聚合任务：统计有效、已提交、已取消数量，并计算是否满足释放条件。
     * 可按 submissionId 钻取单件作品；page 从 1 开始，size 1～100。
     */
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

    /**
     * 汇总单件作品的评审进度与结果释放，是评分口径最关键的读者逻辑。
     *
     * <p><b>不变量：</b>effective 只数非 CANCELLED；submitted 只数 SUBMITTED；cancelled 单独展示。
     * 仅当有效评委在 2～3 人且所有有效任务都已提交时 released=true。取消的评委不补 0 分，
     * 也不进入 average 的分母；计算平均分只取已提交任务的总分。</p>
     *
     * <p>平均分用 HALF_UP 保留两位小数并转字符串；未释放时 average 和 results 均为 null，
     * 防止“还差一位评委就提前看到平均分”。</p>
     */
    private ReviewVos.SubmissionProgressVO progressVO(
            Long submissionId, List<ReviewAssignmentDO> assignments,
            WorkSubmissionDO submission) {
        long effective = assignments.stream().filter(row -> row.getStatus() != CANCELLED).count();
        long submitted = assignments.stream().filter(row -> row.getStatus() == SUBMITTED).count();
        long cancelled = assignments.stream().filter(row -> row.getStatus() == CANCELLED).count();
        // 三个条件缺一不可：人数下限、人数上限、有效任务全部提交。
        boolean released = effective >= 2 && effective <= 3 && effective == submitted;
        String average = null;
        List<ReviewVos.AssignmentResultVO> results = null;
        if (released) {
            List<ReviewAssignmentDO> submittedRows = assignments.stream()
                    .filter(row -> row.getStatus() == SUBMITTED)
                    .toList();
            // 只加 SUBMITTED 的 total_score；CANCELLED 和其它未提交状态不参与分子/分母。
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

    /**
     * 取“当前评委自己的、可处理的”任务。不存在、已删、已取消、非本人统一报 404，
     * 不区分具体原因，避免攻击者用不同错误探测任务 ID 是否存在。
     */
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

    /**
     * 写评分/提交前的任务守卫：归属仍须是本人且未取消；version 必须与页面读取时一致；
     * 只有 PENDING（未开始）或 IN_PROGRESS（保存过草稿）可写，SUBMITTED 只能只读。
     */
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

    /** 写操作时间窗不满足时统一抛业务冲突，提示当前不在可评分阶段。 */
    private void requireScoreWindow(ContestEditionDO edition, LocalDateTime now) {
        if (!scoreWindow(edition, now))
            throw conflict("当前不在评分写入窗口");
    }

    /**
     * 评分窗口为左闭右开 [review_start, publish_start)：评审开始瞬间可评，
     * 公示开始瞬间即关闭。边界直接交给服务端时钟判断，不信任浏览器时间。
     */
    private boolean scoreWindow(ContestEditionDO edition, LocalDateTime now) {
        return edition.getReviewStart() != null
                && edition.getPublishStart() != null
                && !now.isBefore(edition.getReviewStart())
                && now.isBefore(edition.getPublishStart());
    }

    /**
     * 组装盲评可见材料，只保留 visibility_snapshot=BLIND_REVIEW 的快照。
     *
     * <p>材料名称、类型、排序、链接值取自提交时冻结快照，不回查当前模板，避免管理员改配置后
     * 历史评审内容变样。文件只保留未删除记录，并且只暴露 ID/MIME/大小/排序；
     * 不把原文件名、上传人、真实路径交给前端。</p>
     */
    private List<ReviewVos.BlindMaterialVO> blindMaterials(Long submissionId) {
        List<ReviewVos.BlindMaterialVO> result = new ArrayList<>();
        for (WorkSubmissionMaterialDO material
                : submissionMaterialMapper.selectBySubmissionId(submissionId)) {
            if (!BLIND_REVIEW.equals(material.getVisibilitySnapshot())) continue;
            // 新链路只按 submissionMaterialId 关联；同批预取文件元数据避免逐个文件查库。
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

    /**
     * 校验并规范化完整评分列表：最多 10 项、项不可空、rubric_id 为正整数且不重复，
     * 分数必须是 0.00～100.00 且最多两位小数，评论最长 500。TreeMap 让结果顺序稳定，
     * 也使幂等指纹不受请求 JSON 数组排列影响。
     */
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

    /**
     * 新增或更新一个维度的评分。
     * 新评分会写入当时的维度名和权重快照，历史可追溯；更新必须携带旧 version，
     * 若被并发修改则 updated!=1 回滚，防止两位管理员/两个页面互相覆盖。
     */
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

    /** 对本次未出现的旧评分做带版本条件的软删除；并发下删除失败同样回滚整次保存。 */
    private void softDeleteScore(ReviewScoreDO row, Long userId, LocalDateTime now) {
        int version = row.getVersion() == null ? 0 : row.getVersion();
        int updated = scoreMapper.softDelete(row.getId(), version, now, userId);
        if (updated != 1) throw conflict("评分已变化");
    }

    /**
     * 保存草稿时按本次请求重算加权总分：Σ(维度得分 × 维度权重) ÷ 100，
     * 最终 HALF_UP 两位小数。BigDecimal 避免 0.1 这类小数在二进制浮点里的精度误差。
     */
    private BigDecimal weightedTotal(
            List<NormalizedScore> scores, Map<Long, ReviewRubricDO> rubrics) {
        return scores.stream()
                .map(item -> item.score().multiply(
                        rubrics.get(item.rubricId()).getWeight()))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(new BigDecimal("100.00"), 2, RoundingMode.HALF_UP);
    }

    /**
     * 提交确认/进度展示时按数据库已保存评分重算总分；只统计当前仍存在的启用维度，
     * 使用评分行记录的权重快照，并同样除以 100 后 HALF_UP 两位小数。
     */
    private BigDecimal weightedTotalFromScores(
            List<ReviewScoreDO> scores, Map<Long, ReviewRubricDO> rubrics) {
        return scores.stream()
                .filter(score -> rubrics.containsKey(score.getRubricId()))
                .map(score -> score.getScore().multiply(score.getWeight()))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(new BigDecimal("100.00"), 2, RoundingMode.HALF_UP);
    }

    /** 把评分实体映射为接口 VO：分数统一输出两位小数字符串，避免 JS 浮点格式差异。 */
    private ReviewVos.ScoreVO scoreVO(ReviewScoreDO score) {
        return new ReviewVos.ScoreVO(
                String.valueOf(score.getRubricId()), money(score.getScore()),
                score.getComment());
    }

    /** 金额/分数类小数统一格式化为两位小数字符串；null 在必填展示位按 0.00 处理。 */
    private String money(BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** 尚未产生总分时保持 null（例如未提交/取消任务），不能用 0.00 冒充真实得分。 */
    private String moneyOrNull(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * 单维度分数校验：必须已是最多两位小数（UNNECESSARY 不舍入，1.234 直接拒绝），
     * 范围 [0.00,100.00]。任何格式/范围问题统一转成参数错误。
     */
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

    /** 可选文本去首尾空白；空白转 null，超过最大长度报错。 */
    private String optionalText(String value, String field, int max) {
        String normalized = trim(value);
        if (normalized != null && normalized.length() > max)
            throw invalid(field + " 长度非法");
        return normalized;
    }

    /**
     * 维度读取的二级授权：先要求已登录并加载最新权限快照；管理员必须确实管理该届次；
     * 不是管理员时，必须有分配给自己的该届次任务才可读（取消任务仍可由 selectByReviewer
     * 的结果决定是否被过滤，实际盲评详情另有更严格的 requireOwnedAssignment）。
     */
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

    /** 取届次并强制校验当前用户可管理它；管理端所有写入口先过这一关。 */
    private ContestEditionDO managedEdition(Long id) {
        ContestEditionDO edition = requireEdition(id);
        authorizationService.requireContestEventManageable(edition);
        return edition;
    }
    /** 按主键取届次，不存在统一 404。 */
    private ContestEditionDO requireEdition(Long id) {
        ContestEditionDO e = id == null ? null : editionMapper.selectById(id);
        if (e == null) throw notFound("届次不存在");
        return e;
    }
    /**
     * 以 SELECT ... FOR UPDATE 锁住届次作品配置行，返回最新提交值。
     * 评分维度修改、首次分配、保存评分、提交评审都先锁同一行，形成统一串行化入口。
     */
    private EditionWorkConfigDO lockConfig(Long editionId) {
        EditionWorkConfigDO c = configMapper.selectByEditionIdForUpdate(editionId);
        if (c == null) throw conflict("评分维度配置不存在");
        return c;
    }
    /** 已写 rubric_frozen_at 即表示评分表已冻结，任何维度 CRUD 都拒绝。 */
    private void requireUnfrozen(EditionWorkConfigDO c) {
        if (c.getRubricFrozenAt() != null) throw conflict("评分维度已冻结");
    }
    /** 带旧版本条件递增评分维度配置版本；更新不到 1 行说明配置被并发改动，抛冲突回滚。 */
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
    /**
     * 冻结前最后检验：有效维度必须 1～10 个，且权重合计精确等于 100.00。
     * 用 compareTo 比较数值而非 equals 比较 scale，同时任何缺失或多余权重都不能冻结。
     */
    private void validateRubricFreeze(List<ReviewRubricDO> rows) {
        if (rows.isEmpty() || rows.size() > 10)
            throw conflict("分配前必须配置 1-10 个评分维度");
        BigDecimal total = rows.stream().map(ReviewRubricDO::getWeight)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(new BigDecimal("100.00")) != 0)
            throw conflict("冻结评分维度时权重合计必须为 100.00");
    }
    /**
     * 校验分配请求结构：每次最多 100 件作品；submission_id 在请求内不可重复；
     * 每件作品的 reviewer_ids 非空、最多 3 人、评委 ID 不重复。
     * 这里只管请求格式；首次 2～3 人/补分配 1 人还要在事务内结合数据库历史判定。
     */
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
    /** 维度 VO：权重固定输出两位小数字符串，附带行版本供管理员编辑时乐观锁使用。 */
    private ReviewVos.RubricVO rubricVO(ReviewRubricDO r) {
        return new ReviewVos.RubricVO(String.valueOf(r.getId()), r.getDimensionName(),
                r.getWeight().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
                r.getScoreRange(), r.getDescription(), r.getSortNo(), r.getVersion());
    }
    /**
     * 管理端任务行 VO：补全所属赛事/届次/作品标题、已完成维度数/总维度数及时间窗。
     * 这是管理员列表用的信息，不返回给盲评评委，因此不涉及匿名化。
     */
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

    /** 数据库中的无时区时间按北京时间加 +08:00 后输出给前端。 */
    private OffsetDateTime offset(LocalDateTime value) {
        return value == null ? null : value.atOffset(OFFSET);
    }
    /** 把接口状态字符串大小写无关地解析为数据库整数；未知值直接报参数错误。 */
    private Map.Entry<Integer, String> parseStatus(String status) {
        for (var e : STATUS.entrySet()) if (e.getValue().equalsIgnoreCase(status)) return e;
        throw invalid("status 参数非法");
    }
    /** 权重必须为 0.01～100.00 的两位小数；不允许 0、负数、三位小数或科学计数法输入。 */
    private BigDecimal weight(String value) {
        try {
            BigDecimal w = new BigDecimal(value).setScale(2, RoundingMode.UNNECESSARY);
            if (w.compareTo(new BigDecimal("0.01")) < 0
                    || w.compareTo(new BigDecimal("100.00")) > 0) throw new NumberFormatException();
            return w;
        } catch (Exception e) { throw invalid("weight 必须为 0.01-100.00 的两位小数"); }
    }
    /** 必填文本：去空白后不能为空且不得超过 max；字段名写进错误信息便于前端定位。 */
    private String text(String value, String field, int max) {
        String v = trim(value);
        if (v == null || v.length() > max) throw invalid(field + " 长度非法");
        return v;
    }
    private String trim(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    /** 接口传 ID 用字符串防 JS 大整数精度丢失；服务端只接受十进制正 Long。 */
    private Long parseId(String value, String field) {
        try { Long id = Long.valueOf(value); if (id <= 0) throw new NumberFormatException(); return id; }
        catch (Exception e) { throw invalid(field + " 必须为正整数"); }
    }
    /** 写操作必须带 1～64 位非空 Idempotency-Key，缺省或超长都拒绝。 */
    private void requireKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64)
            throw invalid("Idempotency-Key 必须为 1-64 位");
    }
    /** 乐观锁版本号从 0 起，null 或负数均为非法参数。 */
    private void requireVersion(Integer version) {
        if (version == null || version < 0) throw invalid("version 必须为非负整数");
    }
    /** 统一取 Asia/Shanghai 当前本地时间；使用注入时钟而不是直接 LocalDateTime.now()。 */
    private LocalDateTime now() { return LocalDateTime.now(clock.withZone(ZONE)); }
    /**
     * 幂等执行模板：作用域是“用户 + 操作名 + Idempotency-Key”，指纹由业务参数组成。
     * 同一键同指纹在 24 小时内返回缓存结果；同键不同指纹会被幂等服务拒绝，防止串单。
     */
    private <T> T execute(Long userId, String operation, String key, Object fp,
                          Class<T> type, Supplier<T> action) {
        return idempotencyService.execute(
                new IdempotencyScope(IdempotencyScope.PrincipalType.USER, String.valueOf(userId)),
                operation, key, fp, TTL, type, action);
    }
    /** 在当前事务内写管理审计，只记录操作者、动作、届次和受影响 ID，不记录评分评论等业务正文。 */
    private void audit(Long userId, String op, Object target, Long editionId) {
        auditService.record(userId, op, Map.of(
                "edition_id", String.valueOf(editionId), "target", target));
    }
    private BizException invalid(String m) { return new BizException(ErrorCode.INVALID_PARAM.getCode(), m); }
    private BizException conflict(String m) { return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), m); }
    private BizException notFound(String m) { return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), m); }
    /** 已完成参数校验、准备进入事务的分配项；reviewerIds 已去重并保持请求顺序。 */
    private record NormalizedAssignmentItem(Long submissionId, List<Long> reviewerIds) {}
    /** 已完成范围/精度校验的评分项，comment 可为 null。 */
    private record NormalizedScore(Long rubricId, BigDecimal score, String comment) {}
}
