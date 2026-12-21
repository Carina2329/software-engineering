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

/**
 * 作品提交与版本管理核心服务（罗同学在作品评审主线上负责的材料快照、冻结与文件绑定部分）。
 *
 * <p><b>业务全貌：</b>一支已终审通过、拥有当前有效报名轮次的队伍，由队长在作品提交窗口内
 * 创建草稿 → 修改内容/动态材料 → 绑定已完成上传的文件 → 提交 → 截止前可撤回再建新版本。
 * 每次创建都会生成新的 {@code version_no}；提交后只读，撤回只把该版本标为 WITHDRAWN，
 * 不会删除历史版本，便于教师/管理员追溯。</p>
 *
 * <p><b>动态材料快照（本任务的重点）：</b></p>
 * <ol>
 *   <li>首次创建草稿时，锁住 {@code edition_work_config}，把当时启用中的材料定义复制到
 *       {@code work_submission_material}，并设置 {@code material_frozen_at}；</li>
 *   <li>之后管理员再修改届次材料模板，只影响模板，历史作品始终读取自己的名称/类型/可见性快照；</li>
 *   <li>新链路关联文件只用 {@code work_file.submission_material_id → work_submission_material.id}，
 *       不再使用旧的 submission_id/file_type 固定材料映射；</li>
 *   <li>文件绑定是“整组替换”：提交的 file_ids 顺序就是展示顺序；未出现的旧关联被删除。
 *       原始文件本身不删除，且同一文件不能被其他队伍作品引用。</li>
 * </ol>
 *
 * <p><b>四道一致性防线：</b></p>
 * <ul>
 *   <li><b>身份与状态：</b>写操作只允许当前队伍的队长，且队伍 APPROVED、当前报名 APPROVED、
 *       提交与队伍属于同一届次，并只允许操作 DRAFT；撤回只允许 SUBMITTED；</li>
 *   <li><b>时间边界：</b>仅 REGISTERING/SUBMITTING 且有 work_deadline，且 now 严格早于截止时间
 *       才可写；等于截止时刻即关闭，已截止返回专用 BUSINESS_DEADLINE_PASSED；</li>
 *   <li><b>并发控制：</b>报名/作品/配置/材料关联按既定顺序 FOR UPDATE；请求 version 做乐观锁，
 *       UPDATE 带旧 version 条件，影响行数不是 1 就抛冲突回滚，防旧页面覆盖新数据；</li>
 *   <li><b>幂等与审计：</b>每个写接口必须带 Idempotency-Key，用户 + 操作 + 键 + 请求指纹在 24 小时内
 *       只执行一次；业务更新、版本递增和审计同一事务，失败一起回滚。</li>
 * </ul>
 *
 * <p><b>读权限：</b>队长永远能读自己队的全部版本（含草稿）；草稿对其他人一律不可见，管理员也不例外。
 * 非草稿版本只有指导教师（TEACHER 且是该队 teacher_id）或有该届次管理范围的管理员能读。
 * 教师/非管理员详情只返回 BLIND_REVIEW 材料，隐藏 ADMIN_ONLY 项；文件真正下载还会由
 * FileAccessGuard 再按文件归属校验一次，并用匿名文件名保护盲评。</p>
 */
@Service
@RequiredArgsConstructor
public class WorkSubmissionServiceImpl implements WorkSubmissionService {

    /** 所有业务日期按北京时间解释，响应时间带 +08:00。 */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final ZoneOffset BUSINESS_OFFSET = ZoneOffset.ofHours(8);
    /** 幂等成功结果保留 24 小时。 */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    /** 列表分页默认 20 条，客户端最多请求 100 条。 */
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    /** upload_task.status=3 表示上传/分片合并完成。 */
    private static final int UPLOAD_COMPLETED = 3;
    /** 与届次模板一致的材料/文件/容量上限；服务端再次校验，不信任前端。 */
    private static final int MAX_MATERIALS = 20;
    private static final int MAX_FILES_PER_MATERIAL = 20;
    private static final int MAX_FILES_PER_SUBMISSION = 100;
    private static final long MAX_FILE_BYTES = 5L * 1024L * 1024L * 1024L;
    private static final long MAX_SUBMISSION_BYTES = 20L * 1024L * 1024L * 1024L;
    private static final int MAX_URL_LENGTH = 1000;
    /** 可能以管理视角查看作品详情的角色；仍必须通过具体届次管理范围校验。 */
    private static final Set<String> ADMIN_ROLES = Set.of(
            "ADMIN",
            "SCHOOL_ADMIN",
            "PROVINCE_ADMIN",
            "NATIONAL_ADMIN",
            "EVENT_MANAGER"
    );
    /** 指导教师角色；仅 TEACHER 且 matches team.teacher_id 才可读正式/撤回作品。 */
    private static final Set<String> TEACHER_ROLES = Set.of("TEACHER");

    /** 作品版本主表 Mapper。 */
    private final WorkSubmissionMapper submissionMapper;
    /** 材料与原始文件的多对多关联表（新链路只用 submissionMaterialId）。 */
    private final WorkFileMapper workFileMapper;
    /** 固定赛题报名级一次性锁：一条报名一旦确定赛题就不能更换。 */
    private final WorkContentLockMapper contentLockMapper;
    /** 届次作品配置主行；材料冻结时间/版本与评分维度共用该行。 */
    private final EditionWorkConfigMapper configMapper;
    /** 管理员维护的动态材料模板定义，用于读取最新上传限制。 */
    private final EditionWorkMaterialMapper materialMapper;
    /** 学生作品自己的动态材料快照，包含名称/类型/模式/可见性/URL 值和版本。 */
    private final WorkSubmissionMaterialMapper submissionMaterialMapper;
    /** 队伍主档、当前报名与指导关系。 */
    private final TeamMapper teamMapper;
    /** 报名轮次及赛道/届次快照，是作品归属合法性的来源。 */
    private final TeamRegistrationMapper registrationMapper;
    /** 届次状态、作品截止和展示信息。 */
    private final ContestEditionMapper editionMapper;
    /** 队伍报名所选赛道，决定作品使用哪种选题模式。 */
    private final ContestTrackMapper trackMapper;
    /** 固定赛题目录，只允许选择当前赛道、未删除且启用的赛题。 */
    private final ContestTopicMapper topicMapper;
    /** 原始文件元数据：上传人、大小、MIME、逻辑删除与原始文件名。 */
    private final FileMapper fileMapper;
    /** 上传任务状态，用于确认文件确实已完成上传/分片合并。 */
    private final UploadTaskMapper uploadTaskMapper;
    /** 队伍身份校验：是否队长、当前用户读范围、届次列表可见性。 */
    private final TeamAuthorizationService teamAuthorizationService;
    /** 赛事管理范围校验：管理员不能借角色越界查看/修改非管辖届次。 */
    private final ContestAuthorizationService contestAuthorizationService;
    /** 授权快照（角色集合），决定能否走教师/管理员只读分支。 */
    private final AuthorizationSnapshotService authorizationSnapshotService;
    /** 取当前登录用户 ID。 */
    private final CurrentUserProvider currentUserProvider;
    /** 幂等执行器，防重复点击/网络重试造成多个版本或重复写文件关联。 */
    private final IdempotencyService idempotencyService;
    /** 校验文件真实内容、扩展名白名单和大小，防只改后缀的伪装文件。 */
    private final WorkFileContentValidator fileContentValidator;
    /** 作品域审计，记录成功写操作，与业务同一事务。 */
    private final WorkAuditService auditService;
    /** 编程式事务模板。 */
    private final TransactionTemplate transactionTemplate;
    /** 可注入时钟，供截止等号边界测试。 */
    private final Clock clock;

    /**
     * 分页列出某届次中当前用户看得到的作品版本。
     *
     * <p>入口先校验届次对当前用户可见；随后对每一行调用 {@link #canRead}：队长看自己队全部版本，
     * 草稿其他人全不可见，教师只看自己指导队伍的正式/撤回版本，管理员只看管辖届次。
     * status 是可选状态过滤，keyword 匹配队伍名/作品标题/内容摘要，team_id 可缩小到某队。
     * 结果按更新时间倒序，NULL 排最后；分页在过滤后的结果上切分并返回 hasMore。</p>
     */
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
            // 行级数据权限：先判可见再判断 status/keyword，避免通过筛选条件探测隐藏草稿。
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

    /**
     * 创建新的作品草稿版本（幂等）。输入为队伍 ID、作品内容、幂等键。
     * 外层校验请求和幂等指纹，事务内由 {@link #doCreate} 完成队长/报名/窗口/冻结快照/审计。
     */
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

    /**
     * 修改草稿的作品内容和 URL 材料（幂等，version 乐观锁）。
     * 只有队长、当前有效报名、DRAFT、提交窗口内才能改；不会改赛道/选题模式，也不会重建材料快照。
     */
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

    /**
     * 正式提交当前草稿（幂等，version 乐观锁）。
     * 提交前服务端重新校验选题模式和所有 REQUIRED 材料；成功后将 DRAFT→SUBMITTED、
     * 写 submit_time/lock_time，后续不再允许编辑，但截止前仍可撤回。
     */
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

    /**
     * 在截止前撤回归档的正式作品（幂等，version 乐观锁）。
     * 只有当前队长可撤回自己队处于 SUBMITTED 的版本；状态改为 WITHDRAWN，
     * 不删除旧版本和评分材料，撤回后可再创建新草稿版本。
     */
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

    /**
     * 整组设置某条动态材料快照关联的文件（幂等，version 乐观锁）。
     *
     * <p>fileIds 是这一项材料最终要展示的完整有序列表，最多 20 个且不可重复。
     * 服务端逐一确认文件由当前队长上传、不属于其他队、上传任务已完成且内容/扩展名/大小符合模板；
     * 再校验整件作品总数≤100、总大小≤20 GiB。注意传入的是 submissionMaterialId（快照行 ID）。</p>
     */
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

    /**
     * 从某条动态材料快照中移除一个文件关联（幂等，version 乐观锁）。
     * 采用“幂等移除”：关联已不存在时直接返回当前列表，不重复递增版本；
     * 只删 work_file 关联行，不删除原文件实体，也不影响其它材料对同一文件的合法引用。
     */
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

    /**
     * 读取单个作品版本详情并计算前端按钮可用性。
     *
     * <p>不可见统一 404，不暴露草稿存在性。可见后：
     * 队长 + DRAFT + 当前报名 + 窗口内 → canEdit/canSubmit；
     * 队长 + SUBMITTED + 当前报名 + 窗口内 → canWithdraw；
     * 已提交或已撤回版本不可编辑。材料按身份裁剪：队长或管理员看全部快照；
     * 其他只读访问者（如指导教师）只拿 BLIND_REVIEW 项，且只返回动态快照，不回退旧固定字段。</p>
     */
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
        // 非队长且非管理员（指导教师）只能看盲评可见材料；管理员范围已由 canRead 校验。
        List<WorkSubmissionMaterialVO> materials = listMaterialSnapshots(
                submission.getId(),
                !leader && !administrator
        );
        return detailResponse(
                submission, materials, canEdit, canSubmit, canWithdraw
        );
    }

    /**
     * 创建草稿的事务核心，也是“动态材料快照 + 冻结模板”的发生点。
     *
     * <p>先锁当前有效报名，确认当前用户仍是队长且队伍/报名均 APPROVED、届次/报名一致、处于提交窗；
     * 同一报名同时只能有一个 DRAFT 或一个 SUBMITTED，存在任一都拒绝创建。随后锁赛道并读取
     * 报名时冻结的赛道名。调用 {@link #lockAndPrepareMaterials} 锁配置、首次冻结模板并读取启用材料。
     * 作品 version_no = 历史最大版本号 + 1；DRAFT 状态 version=0。写入作品后逐项复制材料快照并审计，
     * 所有步骤同一事务。</p>
     */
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
        // 锁报名后重新读取队伍：防止等锁期间队长/当前报名已变化。
        if (!Objects.equals(team.getCurrentRegistrationId(), registration.getId())) {
            throw conflict("报名轮次已变化，请刷新后重试");
        }
        validateRegistrationForWrite(team, registration);
        ContestEditionDO edition = requireEdition(registration.getEditionId());
        requireSubmissionWindow(edition);
        // 动态锁住报名下同状态的版本：同时只能有一份正在编辑的草稿。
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
        // 关键：在第一次建草稿时冻结模板并准备快照；后续管理员修改模板不会影响此作品。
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

    /**
     * 修改草稿的事务核心：按“报名 → 作品 → 内容锁”固定顺序加锁，核对请求版本与库中版本，
     * 再验队长、报名有效、当前报名、DRAFT、提交窗口。applyContent 按赛道选题模式重算内容快照；
     * URL 材料只更新动态快照行的 url_value（逐行 version 乐观锁），不会改名称/可见性/类型。
     * 主表 UPDATE 同时带 id + version + status=DRAFT，影响 0 行即回滚。</p>
     */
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
        // 先做一次快速版本比对；真正的并发胜负仍由下方带旧 version 的 UPDATE 决定。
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
        // 条件更新同时锁定旧版本和 DRAFT 状态，确保不会把已提交版本改回草稿内容。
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

    /**
     * 提交草稿的事务核心：锁报名、作品，校验版本、队长、DRAFT、有效报名、当前报名、提交窗口；
     * {@link #validateSubmissionContent} 强制标题、选题模式以及全部必填材料/文件大小上限。
     * 若是固定赛题模式，调用 {@link #lockPresetTopic} 为这条报名永久锁定所选赛题。
     * 最终带 version+DRAFT 条件更新为 SUBMITTED，写提交时间/锁定时间并审计。</p>
     */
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

        // 固定赛题在正式提交时落报名级锁；草稿阶段可改，首次提交后不可换题。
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

    /**
     * 撤回的事务核心：只允许队长撤回当前有效报名下 SUBMITTED、版本匹配且在提交窗口内的作品。
     * UPDATE 条件同时要求旧 version 和 SUBMITTED，改成 WITHDRAWN 并写撤回时间；
     * 旧版本、材料快照、URL 与文件关系全部保留，供历史查看和之后创建新版本时计算版本号。</p>
     */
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
        // 草稿没有“撤回”语义，已撤回也不能重复撤；只有正式提交可撤回到 WITHDRAWN。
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

    /**
     * 整组设置材料文件关联的事务核心（新链路只认 submissionMaterialId）。
     *
     * <p>先通过 {@link #lockDraftForFileWrite} 锁报名并校验队长/草稿/窗口/version；
     * 再按作品 ID + 快照 ID 锁材料，避免拿别的作品或别的队伍的 submissionMaterialId 越权。
     * 若有序 fileIds 与现有完全相同直接幂等返回、不抬版本。否则逐一验证新文件真实归属、
     * 上传完成、内容/扩展名/大小与模板一致，并核算替换后的作品级上限；接着删除旧关联、
     * 按数组下标 1..n 重新插入 work_file，递增作品版本并写审计。</p>
     */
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
        // 顺序也算语义：相同文件不同排序需要更新 sort_no，只有完全相等才走无副作用返回。
        if (existingIds.equals(fileIds)) {
            return materialFilesResponse(
                    submissionId,
                    submissionMaterialId,
                    existing,
                    locked.submission().getVersion()
            );
        }

        // 不信任 file_id 本身：逐个检查上传人、跨队引用、上传完成态、内容类型/真实大小。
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
        // 先删旧关联再按最终顺序重建；均在事务内，后续版本校验失败会全部回滚。
        for (WorkFileDO link : existing) {
            workFileMapper.deleteById(link.getId());
        }
        for (int index = 0; index < fileIds.size(); index++) {
            WorkFileDO inserted = new WorkFileDO();
            // 新链路核心：只写 submissionMaterialId；旧 submission_id/file_type 字段不再使用。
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

    /**
     * 幂等移除单个文件关联的事务核心：锁报名/草稿/版本后，按 (submissionMaterialId,fileId) 锁关联；
     * 本来就不存在则直接返回现状。存在则只删关联行、抬作品版本并审计，不删 file 原始实体。
     * 返回剩余 file_id 列表与递增后的作品版本。</p>
     */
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

    /**
     * 正式提交前的最终内容验收，把“草稿可以先空着，提交必须完整”落实在服务端。
     *
     * <p>按冻结的赛道选题模式检查：NO_TOPIC 不得关联赛题；SINGLE_TOPIC 必有统一主题；
     * PRESET_TOPICS 的题目必须仍存在、启用且属于本赛道；SELF_PROPOSED 必填项目名/方向/简介。
     * 再遍历每一条动态材料快照：启用项数量≤20、每项文件≤20、原始文件不得失效、
     * FILE 与 URL 两类字段互斥、DISABLED 材料不得再保留内容、REQUIRED 材料必须完成。
     * 文件型还校验 URL 值并验证 HTTP/HTTPS；最后校验整件作品≤100 个文件、总大小≤20 GiB。</p>
     */
    private void validateSubmissionContent(
            WorkSubmissionDO submission,
            ContestTrackDO track
    ) {
        if (!hasText(submission.getWorkTitle())) {
            throw invalid("作品标题不能为空");
        }
        TrackTopicMode mode = parseTrackMode(submission.getTopicModeSnapshot());
        // 四种选题模式互斥，只校验当前赛道冻结的那一种，避免旧字段残留造成误判。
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
            // 材料种类决定哪些字段合法：FILE 只能有文件关联，URL 只能有合法链接，不能混填。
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

    /**
     * 固定赛题的一次性报名级锁定：按 registrationId FOR UPDATE 查 work_content_lock。
     * 已有锁时只接受相同 topicId，任何换题尝试都冲突；没有锁时重新校验赛题归属并插入锁行，
     * 数据库唯一键兜底并发重复提交。锁保存题目 ID/编码/名称快照，报名之后不能换题。</p>
     */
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

    /**
     * 按赛道当前选题模式把请求内容写入实体的对应快照字段。
     * 先清空所有模式的字段，再仅填充当前模式：SINGLE_TOPIC 复制赛道统一主题；
     * PRESET_TOPICS 校验并复制赛题编码/名称/描述，已有锁时忽略空值并强制使用锁定题；
     * SELF_PROPOSED 填项目字段；NO_TOPIC 不保留任何选题内容。这样切换模式不会残留脏字段。</p>
     */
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
        // 先把非当前模式字段全部置空，再按模式填充，防止上次输入残留到另一种模式。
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

    /**
     * 锁定并准备动态材料模板：FOR UPDATE 读届次作品配置，没有则创建版本 0 主行；
     * 锁住全部启用材料定义并排除 DISABLED 模式。首次调用（material_frozen_at 为 null）时
     * 用条件更新写入冻结时间，从此管理端不能再改模板；返回当时 material_version 和材料定义。
     *
     * <p>这是“历史作品不受管理员后续修改影响”的第一层保证：冻结和草稿创建同事务；
     * 第二层保证是紧接着把名称/类型/模式/可见性/排序逐项复制到作品专属快照。</p>
     */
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
        // 只有首个草稿会走到这里；isNull 条件与配置行锁共同确保冻结时间只写一次。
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

    /**
     * 把届次模板行复制为该作品专属的动态材料快照。
     * 每行记录 submission_id、来源 edition_material_id，以及当时冻结的名称/类型/模式/可见性/排序；
     * 初始 url_value 为空，文件稍后通过 submission_material_id 绑定。自此读取详情只读快照，
     * 管理员修改或停用模板不会改写历史作品结构，也不会回退旧的固定材料列。</p>
     */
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

    /**
     * 修改草稿中 URL 型动态材料的值（局部列表，可只提交部分项，null 表示本次不改任何 URL）。
     *
     * <p>逐项校验 submission_material_id 属于当前作品且不重复、快照类型为 URL、材料未 DISABLED；
     * URL 只允许 http/https 且有 host，长度取模板上限（默认 1000）。每行 UPDATE 以当前 version
     * 为条件递增版本，任一并发冲突整个事务回滚。空 URL 被规范化为 null，表示清空该链接。</p>
     */
    private void updateMaterialUrls(
            Long submissionId,
            List<WorkMaterialUrlUpdateRequest> updates,
            Long operatorId,
            LocalDateTime now
    ) {
        // null 与空列表不同：null 表示“本次不改 URL 材料”，直接保留现状。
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

    /**
     * 所有材料文件写操作的统一入口守卫：锁有效报名与作品，快速比对版本，
     * 再确认当前用户是该队队长、报名与队伍均 APPROVED、作品仍是 DRAFT、作品属于当前报名、
     * 仍在提交窗口。返回已加锁的作品和队伍，后续步骤共享这次一致性快照。
     */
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

    /**
     * 取当前作品下可写的 FILE 材料快照（SQL 同时按 submission_id + 快照 id + 行锁）。
     * 不属于该作品按 404 防探测；URL 类型报参数错误；DISABLED 项已关闭不可绑定。
     */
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

    /**
     * 根据快照保存的 edition_material_id 取届次模板定义，仅用于读取最新上传限制（扩展名/大小等）。
     * 展示名称/结构仍用快照，模板只作为上传约束；定义缺失说明配置不一致，拒绝继续写文件。
     */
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

    /**
     * 校验“替换某材料整组文件后”的作品级容量，而不是只看新文件。
     *
     * <p>总量公式 = 作品当前总字节 − 被替换旧文件字节 + 新文件字节；
     * 个数公式 = 当前关联数 − 旧关联数 + 新文件数。另要求每个文件大小>0且不超过该材料上限
     * （模板限制与系统 5 GiB 取更小者）。因此用一个 4 GiB 文件替换旧文件时不会把旧大小重复计算，
     * 也不能通过多次局部替换绕过 20 GiB 总量。</p>
     */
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

    /** 抽取创建请求中允许写入的内容并逐字段做长度/ID 规范化；track/topic 模式不信任请求。 */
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

    /** 更新请求与创建共用同一内容白名单，避免更新入口漏掉长度或空值清洗。 */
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

    /**
     * 关联文件前的真实性/合规检查：
     * 文件存在且未逻辑删除 → 必须是当前队长本人上传（不能借用他人文件 ID）→
     * 未被其他队伍作品引用（同队其他作品/材料可复用）→ 若存在 upload_task，必须至少有一条
     * status=3 的完成记录（未完成上传或分片合并拒绝）→ 最后用内容校验器核对真实类型/扩展名/大小。
     */
    private void requireCompletedFile(
            FileDO file,
            Long uploaderId,
            Long teamId,
            EditionWorkMaterialDO material
    ) {
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw notFound("文件不存在或对当前用户不可见");
        }
        // 文件中心的上传人就是归属凭证；仅凭知道 fileId 不能把他人的文件挂到自己作品。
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
        // 有上传任务记录时必须出现“已完成”记录，堵住只传了一部分就绑定的情况。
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

    /**
     * 把某作品的全部动态材料快照映射为详情 VO，只走新链路关联。
     *
     * <p>blindReviewOnly=true 时过滤掉 visibility_snapshot 不是 BLIND_REVIEW 的材料（如 ADMIN_ONLY）。
     * 文件从 work_file 按 submission_material_id 查，再取未删除的原始元数据；失效文件跳过。
     * 此方法给队长/管理员/教师详情复用，因此教师与非管理员拿到的都是裁剪后的只读材料。</p>
     */
    private List<WorkSubmissionMaterialVO> listMaterialSnapshots(
            Long submissionId,
            boolean blindReviewOnly
    ) {
        List<WorkSubmissionMaterialVO> result = new ArrayList<>();
        for (WorkSubmissionMaterialDO material :
                submissionMaterialMapper.selectBySubmissionId(submissionId)) {
            // 教师等只读受众走最小可见范围，ADMIN_ONLY 材料连存在性都不展示。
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

    /** 组装完整作品详情 VO；时间统一带 +08:00，版本和各操作可用标志一并返回前端。 */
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

    /** 不返回材料版本的重载，供更新/提交/撤回等不涉及模板版本的响应复用。 */
    private WorkSubmissionVersionVO versionResponse(WorkSubmissionDO submission) {
        return versionResponse(submission, null);
    }

    /** 作品版本写操作统一响应：作品 ID、状态名、乐观锁版本、业务版本号及可选模板版本。 */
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

    /** 按 sort_no 排序把 WorkFile 关联映射为前端需要的 file_id 字符串列表。 */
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

    /**
     * 作品读取权限的单一判定点（列表和详情都调用）：
     * 队长可读本队所有版本（含草稿）→ 草稿对其他任何人（含教师/管理员）拒绝 →
     * 指导教师仅能读自己指导队伍的正式/撤回作品 → 管理员仅能读可管理届次的作品 → 其余拒绝。
     * 注意顺序：草稿检查必须先于教师/管理员分支，保证未提交内容不外泄。
     */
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
        // 草稿只属于队长；教师、管理员、普通同学即使有角色也不能越过这条隔离线。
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

    /**
     * 只读展示用的可写性判断：队伍 APPROVED、作品属于当前有效报名、当前处于作品提交窗口。
     * 它不判断是否 DRAFT 或是否队长，调用方 detail 会另加身份与状态条件。
     */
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

    /** 写操作要求：队伍终审 APPROVED、当前报名轮次 APPROVED、两者属于同一届次，缺一不可。 */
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

    /** 队伍当前报名和作品归属报名都必须是本次锁定的报名，防切换报名轮次后继续写旧作品。 */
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

    /**
     * 服务端提交窗口守卫：不在窗口时，如果已到/超过 work_deadline，返回专用截止错误
     * BUSINESS_DEADLINE_PASSED；否则（状态不对/尚未配置截止）返回非法状态。调用方拿不到放权。
     */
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

    /**
     * 提交窗口判定：届次状态必须为 REGISTERING 或 SUBMITTING，截止时间已配置，
     * 且 now &lt; work_deadline。截止瞬间关闭，不接受压线写入。
     */
    private boolean submissionOpen(ContestEditionDO edition, LocalDateTime now) {
        EditionStatus status = EditionStatus.fromDatabaseValue(edition.getStatus());
        return (status == EditionStatus.REGISTERING || status == EditionStatus.SUBMITTING)
                && edition.getWorkDeadline() != null
                && now.isBefore(edition.getWorkDeadline());
    }

    /** 仅 DRAFT 可编辑/提交/绑定文件；正式提交和已撤回版本都是不可变历史。 */
    private void requireDraft(WorkSubmissionDO submission) {
        if (!Integer.valueOf(WorkSubmissionStatus.DRAFT.databaseValue())
                .equals(submission.getStatus())) {
            throw invalidState("当前作品版本不是草稿");
        }
    }

    /**
     * 固定赛题合法性：题目存在、未逻辑删除、status=1 启用，且 track_id 等于作品报名赛道；
     * 不能选别的赛道的题，也不能选已停用/已删除的题。
     */
    private void validateTopic(ContestTopicDO topic, ContestTrackDO track) {
        if (topic == null
                || Integer.valueOf(1).equals(topic.getDeleted())
                || !Integer.valueOf(1).equals(topic.getStatus())
                || !Objects.equals(topic.getTrackId(), track.getId())) {
            throw conflict("所选固定赛题不存在、已停用或不属于当前赛道");
        }
    }

    /**
     * URL 材料校验：先按模板长度上限 trim，空白转 null（表示清空）；
     * 非空必须是可解析 URI、协议只允许 http/https（大小写无关）且必须有 host。
     * 拒绝 javascript:、data:、file: 等危险协议和无主机字符串，返回值保存规范后的文本。
     */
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

    /** 列表卡片的摘要列按选题模式取统一主题/固定赛题名/自拟项目名，无主题则回退作品标题。 */
    private String contentSummary(WorkSubmissionDO submission) {
        TrackTopicMode mode = parseTrackMode(submission.getTopicModeSnapshot());
        return switch (mode) {
            case SINGLE_TOPIC -> submission.getSingleTopicTitleSnapshot();
            case PRESET_TOPICS -> submission.getTopicNameSnapshot();
            case SELF_PROPOSED -> submission.getProjectName();
            case NO_TOPIC -> submission.getWorkTitle();
        };
    }

    /** 按主键取未逻辑删除的作品版本；不存在统一 404，不泄露其它队伍数据。 */
    private WorkSubmissionDO requireSubmission(Long id) {
        WorkSubmissionDO submission = id == null ? null : submissionMapper.selectById(id);
        if (submission == null) {
            throw notFound("作品版本不存在");
        }
        return submission;
    }

    /** 取未删除队伍；队伍不存在同样按业务资源缺失处理。 */
    private TeamDO requireTeam(Long id) {
        TeamDO team = id == null ? null : teamMapper.selectById(id);
        if (team == null) {
            throw notFound("队伍不存在");
        }
        return team;
    }

    /** 取届次主档，时间窗和状态均以数据库当前值为准。 */
    private ContestEditionDO requireEdition(Long id) {
        ContestEditionDO edition = id == null ? null : editionMapper.selectById(id);
        if (edition == null) {
            throw notFound("届次不存在");
        }
        return edition;
    }

    /** 取报名时冻结的赛道 ID 对应赛道，用于按原始选题模式解释内容。 */
    private ContestTrackDO requireTrack(Long id) {
        ContestTrackDO track = id == null ? null : trackMapper.selectById(id);
        if (track == null) {
            throw conflict("报名赛道不存在");
        }
        return track;
    }

    /** 列表 status 过滤可选；空值不过滤，非空必须是合法状态名，否则参数错误。 */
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

    /** 解析库中保存的选题模式字符串；未知模式拒绝继续，避免用错内容规则。 */
    private TrackTopicMode parseTrackMode(String value) {
        try {
            return TrackTopicMode.parse(value);
        } catch (IllegalArgumentException exception) {
            throw conflict("作品内容模式配置非法");
        }
    }

    /** 解析动态材料模式（REQUIRED/OPTIONAL/DISABLED）；非法值直接拒绝。 */
    private WorkMaterialMode parseMaterialMode(String value) {
        try {
            return WorkMaterialMode.parse(value);
        } catch (IllegalArgumentException exception) {
            throw conflict("作品材料配置非法");
        }
    }

    /** 关键词在内存中大小写无关地匹配队伍名、作品标题和按模式计算的摘要。 */
    private boolean containsKeyword(TeamDO team, WorkSubmissionDO submission, String keyword) {
        return hasText(submission.getWorkTitle())
                && submission.getWorkTitle().toLowerCase(Locale.ROOT)
                .contains(keyword.toLowerCase(Locale.ROOT))
                || hasText(team.getTeamName())
                && team.getTeamName().toLowerCase(Locale.ROOT)
                .contains(keyword.toLowerCase(Locale.ROOT));
    }

    /** 列表关键词去首尾空白，空串转 null；最长 64 字符，防止超长输入拖慢内存筛选。 */
    private String normalizeKeyword(String value) {
        String normalized = trimToNull(value);
        if (normalized != null && normalized.length() > 64) {
            throw invalid("keyword 不能超过 64 个字符");
        }
        return normalized;
    }

    /** 页码缺省为 1，小于 1 报参数错误；分页值不直接拼 SQL，仅用于内存列表切片。 */
    private int normalizePage(Integer page) {
        if (page == null) {
            return 1;
        }
        if (page < 1) {
            throw invalid("page 必须大于等于 1");
        }
        return page;
    }

    /** 每页条数缺省 20；超过 100 直接报错，避免一次返回过多记录。 */
    private int normalizeSize(Integer size) {
        if (size == null) {
            return DEFAULT_PAGE_SIZE;
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw invalid("size 必须在 1-" + MAX_PAGE_SIZE + " 之间");
        }
        return size;
    }

    /** 可选短文本统一 trim，空串转 null，超长报错；是各请求字段长度控制的基础函数。 */
    private String normalizeOptional(String value, int maxLength) {
        String normalized = trimToNull(value);
        if (normalized != null && normalized.length() > maxLength) {
            throw invalid("字段长度不能超过 " + maxLength);
        }
        return normalized;
    }

    /** 可选 ID：空白为 null，否则必须是正 Long 字符串。 */
    private Long parseOptionalId(String value, String fieldName) {
        return hasText(value) ? parseId(value, fieldName) : null;
    }

    /** 接口 ID 以字符串传输，解析正 Long；非法/0/负数报对应字段参数错误。 */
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

    /**
     * 解析整组文件 ID：null 非法（清空应传空数组），最多 20 个，每个必须正 Long 且不可重复；
     * LinkedHashSet 保留前端选择的顺序，随后重新编号 sort_no。
     */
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

    /** 创建请求幂等指纹：队伍 ID + 所有可编辑内容字段；内容不同绝不能复用同一幂等键。 */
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

    /** 更新请求幂等指纹：更新内容 + material_urls + submission_id + 乐观锁版本。 */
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

    /**
     * 幂等执行包装：作用域为“当前用户 + 操作名”，键为 Idempotency-Key，值为请求指纹；
     * 24 小时内同键同指纹复用首次结果，同键不同指纹报冲突。传入的 action 内再开数据库事务。
     */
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

    /** 请求内容的内存中转对象，所有字段已完成去空白和长度校验，尚未绑定赛道模式。 */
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

    /** 建草稿时冻结模板的结果：当时模板版本 + 要复制的启用材料定义。 */
    private record PreparedMaterials(
            int materialVersion,
            List<EditionWorkMaterialDO> materials
    ) {
    }

    /** 文件写操作已锁定的上下文：作品最新行与所属队伍。 */
    private record LockedDraft(
            WorkSubmissionDO submission,
            TeamDO team
    ) {
    }
}
