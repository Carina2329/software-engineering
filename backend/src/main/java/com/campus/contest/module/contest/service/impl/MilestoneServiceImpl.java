package com.campus.contest.module.contest.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.contest.dto.MilestoneCreateRequest;
import com.campus.contest.module.contest.dto.MilestoneUpdateRequest;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.entity.ContestMilestoneDO;
import com.campus.contest.module.contest.enums.EditionStatus;
import com.campus.contest.module.contest.enums.MilestoneNodeType;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.mapper.ContestMilestoneMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.contest.service.MilestoneService;
import com.campus.contest.module.contest.vo.MilestoneCreateVO;
import com.campus.contest.module.contest.vo.MilestoneVO;
import com.campus.contest.module.contest.vo.MilestoneVersionVO;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 赛程节点业务实现。
 *
 * <p>赛程节点是届次时间线的可配置明细，但并非孤立数据：节点的类型和时间必须与届次的
 * 报名截止、作品截止、评审开始、公示区间保持逻辑一致；届次归档或公示结束后也不能再改。</p>
 */
@Service
@RequiredArgsConstructor
public class MilestoneServiceImpl implements MilestoneService {

    /** 业务时区，用于生成创建/修改时间。 */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /** 接口时间统一使用 +08:00 偏移。 */
    private static final ZoneOffset SHANGHAI_OFFSET = ZoneOffset.ofHours(8);
    /** 幂等结果默认保留时间。 */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);

    /** 届次基础表访问。 */
    private final ContestEditionMapper editionMapper;
    /** 带可见范围过滤的届次查询。 */
    private final ContestAccessMapper accessMapper;
    /** 赛程节点 CRUD。 */
    private final ContestMilestoneMapper milestoneMapper;
    /** 组织与赛事数据范围校验。 */
    private final ContestAuthorizationService authorizationService;
    /** 公共幂等服务。 */
    private final IdempotencyService idempotencyService;
    /** 当前操作人。 */
    private final CurrentUserProvider currentUserProvider;
    /** 公共审计写入适配器。 */
    private final ContestAuditService auditService;
    /** 编程式事务模板。 */
    private final TransactionTemplate transactionTemplate;

    /** 查询某届次下启用的赛程节点，按开始时间和 ID 稳定排序。 */
    @Override
    public List<MilestoneVO> list(Long editionId) {
        requireVisibleEdition(editionId);
        return milestoneMapper.selectList(
                        Wrappers.<ContestMilestoneDO>lambdaQuery()
                                .eq(ContestMilestoneDO::getEditionId, editionId)
                                .orderByAsc(ContestMilestoneDO::getStartTime)
                                .orderByAsc(ContestMilestoneDO::getId)
                ).stream()
                .map(MilestoneVO::from)
                .toList();
    }

    /**
     * 新增赛程节点。
     *
     * <p>先检查届次可见且可编辑，再解析节点类型并把带偏移时间转换为上海业务时间；
     * 幂等指纹包含届次、类型、名称、起止时间和启用状态，防止重复点击生成两条节点。</p>
     */
    @Override
    public MilestoneCreateVO create(
            Long editionId,
            MilestoneCreateRequest request,
            String idempotencyKey
    ) {
        requireEditableEdition(editionId);
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        MilestoneNodeType nodeType = parseNodeType(request.getNodeType());
        String nodeName = requiredText(request.getNodeName());
        LocalDateTime start = toBusinessTime(request.getStartTime());
        LocalDateTime end = toBusinessTime(request.getEndTime());
        requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();

        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("edition_id", String.valueOf(editionId));
        fingerprint.put("node_type", nodeType.name());
        fingerprint.put("node_name", nodeName);
        fingerprint.put("start_time", start);
        fingerprint.put("end_time", end);
        fingerprint.put("enabled", request.getEnabled());

        return executeIdempotently(
                operatorId, "EDITION_MILESTONE_CREATE", idempotencyKey,
                fingerprint, MilestoneCreateVO.class,
                () -> doCreate(
                        editionId, nodeType, nodeName, start, end,
                        !Boolean.FALSE.equals(request.getEnabled()), operatorId
                )
        );
    }

    /**
     * 修改赛程节点。
     *
     * <p>先定位节点并通过其 editionId 校验赛事管理范围；之后所有字段都在事务内与数据库最新
     * 状态比较，避免拿着旧版本覆盖别人的修改。</p>
     */
    @Override
    public MilestoneVersionVO update(
            Long milestoneId,
            MilestoneUpdateRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        requireVersion(request.getVersion());
        if (request.getNodeName() == null
                && request.getStartTime() == null
                && request.getEndTime() == null
                && request.getEnabled() == null) {
            throw invalidParam("至少提交一个需要修改的赛程节点字段");
        }
        ContestMilestoneDO existing = requireMilestone(milestoneId);
        authorizationService.requireEventManageable(existing.getEditionId());
        String nodeName = request.getNodeName() == null ? null : requiredText(request.getNodeName());
        String optionalKey = trimToNull(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();

        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("milestone_id", String.valueOf(milestoneId));
        fingerprint.put("node_name", nodeName);
        fingerprint.put("start_time", toBusinessTime(request.getStartTime()));
        fingerprint.put("end_time", toBusinessTime(request.getEndTime()));
        fingerprint.put("enabled", request.getEnabled());
        fingerprint.put("version", request.getVersion());

        return executeOptionallyIdempotently(
                operatorId, "EDITION_MILESTONE_UPDATE", optionalKey,
                fingerprint, MilestoneVersionVO.class,
                () -> doUpdate(milestoneId, request, nodeName, operatorId)
        );
    }

    /** 事务内真正插入节点并写审计；所有校验失败都会回滚事务。 */
    private MilestoneCreateVO doCreate(
            Long editionId,
            MilestoneNodeType nodeType,
            String nodeName,
            LocalDateTime start,
            LocalDateTime end,
            boolean enabled,
            Long operatorId
    ) {
        return transactionTemplate.execute(status -> {
            ContestEditionDO edition = requireEditableEdition(editionId);
            validateNode(edition, nodeType, start, end);
            LocalDateTime now = LocalDateTime.now(BUSINESS_ZONE);
            ContestMilestoneDO entity = new ContestMilestoneDO();
            entity.setEditionId(editionId);
            entity.setNodeType(nodeType.name());
            entity.setNodeName(nodeName);
            entity.setStartTime(start);
            entity.setEndTime(end);
            entity.setEnabled(enabled ? 1 : 0);
            entity.setCreatedAt(now);
            entity.setCreatedBy(operatorId);
            entity.setUpdatedAt(now);
            entity.setUpdatedBy(operatorId);
            entity.setDeleted(0);
            entity.setVersion(0);
            milestoneMapper.insert(entity);
            auditService.record(operatorId, "EDITION_MILESTONE_CREATE", Map.of(
                    "edition_id", String.valueOf(editionId),
                    "milestone_id", String.valueOf(entity.getId()),
                    "node_type", nodeType.name()
            ));
            return new MilestoneCreateVO(String.valueOf(entity.getId()));
        });
    }

    /** 事务内按版本更新节点，只用请求中非空字段覆盖数据库值。 */
    private MilestoneVersionVO doUpdate(
            Long milestoneId,
            MilestoneUpdateRequest request,
            String nodeName,
            Long operatorId
    ) {
        return transactionTemplate.execute(status -> {
            ContestMilestoneDO existing = requireMilestone(milestoneId);
            if (!Objects.equals(existing.getVersion(), request.getVersion())) {
                throw versionConflict();
            }
            ContestEditionDO edition = requireEditableEdition(existing.getEditionId());
            LocalDateTime start = request.getStartTime() == null
                    ? existing.getStartTime()
                    : toBusinessTime(request.getStartTime());
            LocalDateTime end = request.getEndTime() == null
                    ? existing.getEndTime()
                    : toBusinessTime(request.getEndTime());
            validateNode(edition, MilestoneNodeType.parse(existing.getNodeType()), start, end);

            ContestMilestoneDO update = new ContestMilestoneDO();
            update.setId(milestoneId);
            update.setNodeName(nodeName);
            update.setStartTime(request.getStartTime() == null ? null : start);
            update.setEndTime(request.getEndTime() == null ? null : end);
            update.setEnabled(request.getEnabled() == null ? null : (request.getEnabled() ? 1 : 0));
            update.setUpdatedAt(LocalDateTime.now(BUSINESS_ZONE));
            update.setUpdatedBy(operatorId);
            update.setVersion(request.getVersion());
            if (milestoneMapper.updateById(update) != 1) {
                throw versionConflict();
            }
            auditService.record(operatorId, "EDITION_MILESTONE_UPDATE", Map.of(
                    "milestone_id", String.valueOf(milestoneId),
                    "before_version", request.getVersion(),
                    "after_version", request.getVersion() + 1
            ));
            return new MilestoneVersionVO(String.valueOf(milestoneId), request.getVersion() + 1);
        });
    }

    /**
     * 校验节点时间与届次主赛程的约束。
     *
     * <p>所有节点先要求 start < end；报名、作品、评审、公示节点再分别与届次的截止/开始区间
     * 比较，防止前台展示的时间线自相矛盾。</p>
     */
    private void validateNode(
            ContestEditionDO edition,
            MilestoneNodeType nodeType,
            LocalDateTime start,
            LocalDateTime end
    ) {
        if (start == null || end == null || !start.isBefore(end)) {
            throw invalidParam("赛程节点开始时间必须早于结束时间");
        }
        switch (nodeType) {
            case REGISTER_END -> {
                if (edition.getWorkDeadline() != null && end.isAfter(edition.getWorkDeadline())) {
                    throw invalidParam("报名结束节点不能晚于作品截止时间");
                }
            }
            case WORK_END -> {
                if (edition.getRegisterDeadline() != null
                        && start.isBefore(edition.getRegisterDeadline())) {
                    throw invalidParam("作品结束节点不能早于报名截止时间");
                }
                if (edition.getPublishStart() != null && end.isAfter(edition.getPublishStart())) {
                    throw invalidParam("作品结束节点不能晚于公示开始时间");
                }
            }
            case REVIEW -> {
                if (edition.getWorkDeadline() != null
                        && start.isBefore(edition.getWorkDeadline())) {
                    throw invalidParam("评审节点不能早于作品截止时间");
                }
                if (edition.getPublishEnd() != null && end.isAfter(edition.getPublishEnd())) {
                    throw invalidParam("评审节点不能晚于公示结束时间");
                }
            }
            case PUBLISH -> {
                if (edition.getReviewStart() != null
                        && start.isBefore(edition.getReviewStart())) {
                    throw invalidParam("公示节点不能早于评审开始时间");
                }
                if (edition.getPublishEnd() != null && end.isAfter(edition.getPublishEnd())) {
                    throw invalidParam("公示节点不能晚于公示结束时间");
                }
            }
        }
    }

    /** 按普通用户可见范围读取届次，不满足可见性或逻辑已删除时统一返回不存在。 */
    private ContestEditionDO requireVisibleEdition(Long editionId) {
        ContestAccessCriteria criteria = authorizationService.currentAccessCriteria();
        criteria.setEditionId(editionId);
        ContestEditionDO edition = accessMapper.selectEditionById(criteria);
        if (edition == null) {
            throw notFound("届次不存在或对当前用户不可见");
        }
        return edition;
    }

    /**
     * 读取可编辑的届次并校验管理范围。
     *
     * <p>草稿允许编辑；已归档或公示结束后的届次只读。其他状态在时间未结束时仍允许调整，
     * 因为赛程可能延期，但必须由有权限的管理员操作。</p>
     */
    private ContestEditionDO requireEditableEdition(Long editionId) {
        ContestEditionDO edition = editionMapper.selectById(editionId);
        if (edition == null) {
            throw notFound("届次不存在");
        }
        authorizationService.requireContestEventManageable(edition);
        LocalDateTime now = LocalDateTime.now(BUSINESS_ZONE);
        EditionStatus status = EditionStatus.fromDatabaseValue(edition.getStatus());
        if (status != EditionStatus.DRAFT
                && (status == EditionStatus.ARCHIVED
                || (edition.getPublishEnd() != null && now.isAfter(edition.getPublishEnd())))) {
            throw new BizException(
                    ErrorCode.INVALID_STATE_TRANSITION.getCode(),
                    "届次已只读，不能修改赛程节点"
            );
        }
        return edition;
    }

    /** 读取赛程节点，不存在时返回 404。 */
    private ContestMilestoneDO requireMilestone(Long milestoneId) {
        ContestMilestoneDO milestone =
                milestoneId == null ? null : milestoneMapper.selectById(milestoneId);
        if (milestone == null) {
            throw notFound("赛程节点不存在");
        }
        return milestone;
    }

    /** 解析节点类型并转成参数异常。 */
    private MilestoneNodeType parseNodeType(String value) {
        try {
            return MilestoneNodeType.parse(value);
        } catch (IllegalArgumentException exception) {
            throw invalidParam(exception.getMessage());
        }
    }

    /** 校验节点名称必填且不超过 64 字符。 */
    private String requiredText(String value) {
        String normalized = trimToNull(value);
        if (normalized == null || normalized.length() > 64) {
            throw invalidParam("node_name 长度必须为 1-64");
        }
        return normalized;
    }

    /** 将空白字符串视为 null。 */
    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** 把任意时区的 ISO 时间转换到 Asia/Shanghai，再保存为数据库 LocalDateTime。 */
    private LocalDateTime toBusinessTime(OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(SHANGHAI_OFFSET).toLocalDateTime();
    }

    /** 验证 version 是非负整数。 */
    private void requireVersion(Integer version) {
        if (version == null || version < 0) {
            throw invalidParam("version 必须为非负整数");
        }
    }

    /** 验证必填幂等键长度，防止 Redis key 被异常大字符串污染。 */
    private void requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
    }

    /** 使用公共幂等服务执行动作，并缓存结果供重复请求读取。 */
    private <T> T executeIdempotently(
            Long operatorId,
            String operation,
            String idempotencyKey,
            Object fingerprint,
            Class<T> resultType,
            Supplier<T> action
    ) {
        return idempotencyService.execute(
                scopeOf(operatorId), operation, idempotencyKey, fingerprint,
                IDEMPOTENCY_TTL, resultType, action
        );
    }

    /** 修改接口的可选幂等包装。 */
    private <T> T executeOptionallyIdempotently(
            Long operatorId,
            String operation,
            String idempotencyKey,
            Object fingerprint,
            Class<T> resultType,
            Supplier<T> action
    ) {
        if (idempotencyKey == null) {
            return action.get();
        }
        if (idempotencyKey.length() > 64) {
            throw invalidParam("Idempotency-Key 长度不能超过 64");
        }
        return executeIdempotently(
                operatorId, operation, idempotencyKey, fingerprint, resultType, action
        );
    }

    /** 幂等作用域按操作人隔离。 */
    private IdempotencyScope scopeOf(Long operatorId) {
        return new IdempotencyScope(
                IdempotencyScope.PrincipalType.USER,
                String.valueOf(operatorId)
        );
    }

    /** 构造参数错误。 */
    private BizException invalidParam(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    /** 构造资源不存在错误。 */
    private BizException notFound(String message) {
        return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), message);
    }

    /** 构造乐观锁冲突错误。 */
    private BizException versionConflict() {
        return new BizException(
                ErrorCode.BUSINESS_CONFLICT.getCode(),
                "数据已被他人修改，请刷新后重试"
        );
    }
}
