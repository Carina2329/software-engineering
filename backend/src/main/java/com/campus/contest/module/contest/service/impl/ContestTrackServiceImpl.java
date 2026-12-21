package com.campus.contest.module.contest.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.contest.dto.ContestTopicCreateRequest;
import com.campus.contest.module.contest.dto.ContestTopicUpdateRequest;
import com.campus.contest.module.contest.dto.ContestTrackCreateRequest;
import com.campus.contest.module.contest.dto.ContestTrackUpdateRequest;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.entity.ContestTopicDO;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import com.campus.contest.module.contest.enums.EditionStatus;
import com.campus.contest.module.contest.enums.TrackTopicMode;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.mapper.ContestTeamMapper;
import com.campus.contest.module.contest.mapper.ContestTopicMapper;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.contest.service.ContestTrackService;
import com.campus.contest.module.contest.vo.ContestTopicVO;
import com.campus.contest.module.contest.vo.ContestTopicVersionVO;
import com.campus.contest.module.contest.vo.ContestTrackVersionVO;
import com.campus.contest.module.contest.vo.ContestTrackVO;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 报名赛道与固定赛题业务实现。
 *
 * <p>实现重点不是普通 CRUD，而是“配置什么时候可以改”：一旦有人提交报名或产生作品数据，
 * 赛道/题目的结构就不能再随意变化；所有配置读取也按学生可见视图和管理视图分开。
 * 容易并发冲突的写操作使用数据库行锁 + 乐观锁版本号共同保护。</p>
 */
@Service
@RequiredArgsConstructor
public class ContestTrackServiceImpl implements ContestTrackService {

    /** 业务时间统一使用 Asia/Shanghai。 */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /** 幂等结果缓存时间。 */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);

    /** 赛道表访问。 */
    private final ContestTrackMapper trackMapper;
    /** 固定赛题表访问。 */
    private final ContestTopicMapper topicMapper;
    /** 查询报名/队伍占用，并利用报名行锁串行化配置修改。 */
    private final ContestTeamMapper teamMapper;
    /** 读取届次及其状态。 */
    private final ContestEditionMapper editionMapper;
    /** 带权限过滤的届次可见性查询。 */
    private final ContestAccessMapper accessMapper;
    /** 判断该届次是否已经有作品数据，用于配置冻结。 */
    private final WorkSubmissionMapper workSubmissionMapper;
    /** 赛事管理范围校验。 */
    private final ContestAuthorizationService authorizationService;
    /** 公共幂等服务。 */
    private final IdempotencyService idempotencyService;
    /** 当前登录操作人。 */
    private final CurrentUserProvider currentUserProvider;
    /** 同事务审计写入。 */
    private final ContestAuditService auditService;
    /** 编程式事务模板。 */
    private final TransactionTemplate transactionTemplate;

    /** 学生查看赛道：先确认届次对学生可见，再只返回 status=1 且 visible=1 的赛道。 */
    @Override
    public List<ContestTrackVO> listStudentTracks(Long editionId) {
        ContestAccessCriteria criteria = authorizationService.currentAccessCriteria();
        criteria.setEditionId(editionId);
        ContestEditionDO edition = accessMapper.selectEditionById(criteria);
        if (edition == null) {
            throw notFound("届次不存在或对当前用户不可见");
        }
        return trackMapper.selectVisibleByEdition(editionId).stream()
                .map(ContestTrackVO::from)
                .toList();
    }

    /** 管理端查看赛道：校验赛事管理范围后，返回全部未删除赛道（含隐藏/停用）。 */
    @Override
    public List<ContestTrackVO> listManageTracks(Long editionId) {
        ContestEditionDO edition = requireEdition(editionId);
        authorizationService.requireContestEventManageable(edition);
        return trackMapper.selectByEdition(editionId).stream()
                .map(ContestTrackVO::from)
                .toList();
    }

    /**
     * 创建赛道。
     *
     * <p>控制器已做按钮权限判断，但这里仍要检查具体届次范围、只读状态、字段联动和幂等。
     * 只有校验全部通过后，才把请求交给事务内方法。</p>
     */
    @Override
    public ContestTrackVersionVO createTrack(
            Long editionId,
            ContestTrackCreateRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        ContestEditionDO edition = requireEdition(editionId);
        authorizationService.requireContestEventManageable(edition);
        ensureEditable(edition);
        TrackValues values = validateCreateValues(request);
        requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = trackFingerprint(editionId, values);
        return executeIdempotently(
                operatorId, "TRACK_CREATE", idempotencyKey, fingerprint,
                ContestTrackVersionVO.class,
                () -> doCreateTrack(editionId, values, operatorId)
        );
    }

    /**
     * 修改赛道。
     *
     * <p>先读取赛道与其所属届次，确认可管理且届次未只读。真正的并发检查在事务中通过
     * selectByIdForUpdate 和版本条件执行，避免两个管理员同时覆盖同一字段。</p>
     */
    @Override
    public ContestTrackVersionVO updateTrack(
            Long trackId,
            ContestTrackUpdateRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        requireVersion(request.getVersion());
        requireTrackChange(request);
        ContestTrackDO track = requireTrack(trackId);
        ContestEditionDO edition = requireEdition(track.getEditionId());
        authorizationService.requireContestEventManageable(edition);
        ensureEditable(edition);
        String optionalKey = trimToNull(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = updateFingerprint(trackId, request);
        return executeOptionallyIdempotently(
                operatorId, "TRACK_UPDATE", optionalKey, fingerprint,
                ContestTrackVersionVO.class,
                () -> doUpdateTrack(track, request, operatorId)
        );
    }

    /**
     * 查询赛道下固定赛题。
     *
     * <p>管理端 includeDisabled=true 可看到停用题目；学生端则必须同时满足届次可见、赛道启用，
     * 且当届次没有可见赛道时只有隐藏默认赛道可读，避免猜测 track_id 越权读取。</p>
     */
    @Override
    public List<ContestTopicVO> listTopics(Long trackId, boolean includeDisabled) {
        ContestTrackDO track = requireTrack(trackId);
        if (includeDisabled) {
            ContestEditionDO edition = requireEdition(track.getEditionId());
            authorizationService.requireContestEventManageable(edition);
            return topicMapper.selectByTrack(trackId).stream()
                    .map(ContestTopicVO::from)
                    .toList();
        }
        ContestAccessCriteria criteria = authorizationService.currentAccessCriteria();
        criteria.setEditionId(track.getEditionId());
        ContestEditionDO edition = accessMapper.selectEditionById(criteria);
        if (edition == null) {
            throw notFound("赛道所属届次不存在或对当前用户不可见");
        }
        if (!Integer.valueOf(1).equals(track.getStatus())) {
            throw notFound("赛道已停用或不存在");
        }
        List<ContestTrackDO> visibleTracks = trackMapper.selectVisibleByEdition(track.getEditionId());
        if (visibleTracks.isEmpty()) {
            if (!Integer.valueOf(1).equals(track.getIsDefault())) {
                throw notFound("赛道当前不可用");
            }
        } else if (Integer.valueOf(1).equals(track.getIsDefault())
                || !Integer.valueOf(1).equals(track.getVisible())) {
            throw notFound("赛道当前不可用");
        }
        return topicMapper.selectEnabledByTrack(trackId).stream()
                .map(ContestTopicVO::from)
                .toList();
    }

    /**
     * 新增固定赛题。
     *
     * <p>只有 PRESET_TOPICS 内容模式的启用赛道才能配置固定赛题；报名提交后或已有作品数据后，
     * 题目配置会冻结。编码和名称在事务内还会再做一次唯一性检查。</p>
     */
    @Override
    public ContestTopicVersionVO createTopic(
            Long trackId,
            ContestTopicCreateRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        ContestTrackDO track = requireTrack(trackId);
        ContestEditionDO edition = requireEdition(track.getEditionId());
        authorizationService.requireContestEventManageable(edition);
        ensureEditable(edition);
        if (!TrackTopicMode.PRESET_TOPICS.name().equals(track.getTopicMode())) {
            throw invalidState("只有 PRESET_TOPICS 内容模式的赛道可以配置固定赛题");
        }
        if (!Integer.valueOf(1).equals(track.getStatus())) {
            throw invalidState("停用赛道不能新增固定赛题");
        }
        String topicCode = requiredText(request.getTopicCode(), "topic_code", 32);
        String topicName = requiredText(request.getTopicName(), "topic_name", 128);
        String topicDescription = optionalText(request.getTopicDescription(), 512);
        int sortOrder = request.getSortOrder() == null ? 0 : request.getSortOrder();
        requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("track_id", String.valueOf(trackId));
        fingerprint.put("topic_code", topicCode);
        fingerprint.put("topic_name", topicName);
        fingerprint.put("topic_description", topicDescription);
        fingerprint.put("sort_order", sortOrder);
        return executeIdempotently(
                operatorId, "TOPIC_CREATE", idempotencyKey, fingerprint,
                ContestTopicVersionVO.class,
                () -> doCreateTopic(
                        track, topicCode, topicName, topicDescription, sortOrder, operatorId
                )
        );
    }

    /** 修改固定赛题；归属通过 topic → track → edition 逐级定位并校验权限。 */
    @Override
    public ContestTopicVersionVO updateTopic(
            Long topicId,
            ContestTopicUpdateRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        requireVersion(request.getVersion());
        requireTopicChange(request);
        ContestTopicDO topic = requireTopic(topicId);
        ContestTrackDO track = requireTrack(topic.getTrackId());
        ContestEditionDO edition = requireEdition(track.getEditionId());
        authorizationService.requireContestEventManageable(edition);
        ensureEditable(edition);
        String optionalKey = trimToNull(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("topic_id", String.valueOf(topicId));
        fingerprint.put("version", request.getVersion());
        fingerprint.put("topic_code", request.getTopicCode());
        fingerprint.put("topic_name", request.getTopicName());
        fingerprint.put("topic_description", request.getTopicDescription());
        fingerprint.put("status", request.getStatus());
        fingerprint.put("sort_order", request.getSortOrder());
        return executeOptionallyIdempotently(
                operatorId, "TOPIC_UPDATE", optionalKey, fingerprint,
                ContestTopicVersionVO.class,
                () -> doUpdateTopic(track, topic, request, operatorId)
        );
    }

    /**
     * 事务内新增赛道。
     *
     * <p>先通过报名行锁和作品查询确认配置仍可编辑，再检查可见赛道重名，最后插入并写审计。
     * 任何一步失败都会回滚整个事务。</p>
     */
    private ContestTrackVersionVO doCreateTrack(
            Long editionId,
            TrackValues values,
            Long operatorId
    ) {
        return transactionTemplate.execute(status -> {
            requireNoSubmittedRegistration(editionId);
            requireNoWorkData(editionId);
            if (Integer.valueOf(1).equals(values.visible())) {
                ensureVisibleNameAvailable(editionId, values.trackName(), null);
            }
            LocalDateTime now = LocalDateTime.now(BUSINESS_ZONE);
            ContestTrackDO entity = new ContestTrackDO();
            entity.setEditionId(editionId);
            entity.setTrackName(values.trackName());
            entity.setTrackDescription(values.trackDescription());
            entity.setTopicMode(values.topicMode().name());
            entity.setSingleTopicTitle(values.singleTopicTitle());
            entity.setSingleTopicDescription(values.singleTopicDescription());
            entity.setMaxTeams(values.maxTeams());
            entity.setOccupiedCount(0);
            entity.setStatus(1);
            entity.setIsDefault(0);
            entity.setVisible(values.visible());
            entity.setSortOrder(values.sortOrder());
            entity.setCreatedAt(now);
            entity.setCreatedBy(operatorId);
            entity.setUpdatedAt(now);
            entity.setUpdatedBy(operatorId);
            entity.setDeleted(0);
            entity.setVersion(0);
            try {
                if (trackMapper.insert(entity) != 1) {
                    throw new IllegalStateException("赛道创建失败");
                }
            } catch (DuplicateKeyException exception) {
                throw duplicateTrackName();
            }
            auditService.record(operatorId, "TRACK_CREATE", Map.of(
                    "edition_id", String.valueOf(editionId),
                    "track_id", String.valueOf(entity.getId()),
                    "topic_mode", values.topicMode().name()
            ));
            return new ContestTrackVersionVO(String.valueOf(entity.getId()), 0);
        });
    }

    /**
     * 事务内修改赛道。
     *
     * <p>行锁读取保证版本比较和占用数检查基于最新数据；已有报名时禁止切换内容模式，
     * 已有作品时禁止修改内容配置，名额不能降到当前占用数以下，默认赛道必须保持隐藏且启用。</p>
     */
    private ContestTrackVersionVO doUpdateTrack(
            ContestTrackDO existing,
            ContestTrackUpdateRequest request,
            Long operatorId
    ) {
        return transactionTemplate.execute(status -> {
            ContestTrackDO lockedExisting = trackMapper.selectByIdForUpdate(existing.getId());
            if (lockedExisting == null) {
                throw notFound("赛道不存在");
            }
            if (!Objects.equals(lockedExisting.getVersion(), request.getVersion())) {
                throw versionConflict();
            }
            requireWorkContentEditable(lockedExisting.getEditionId(), request);
            boolean hasSubmittedRegistration = hasSubmittedRegistration(lockedExisting.getEditionId());
            TrackValues values = mergeTrackValues(lockedExisting, request);
            if (hasSubmittedRegistration
                    && values.topicMode() != parseMode(lockedExisting.getTopicMode())) {
                throw invalidState("报名提交后不能修改赛道内容模式");
            }
            if (values.maxTeams() != null
                    && values.maxTeams() < lockedExisting.getOccupiedCount()) {
                throw invalidParam("赛道名额不能低于当前占用数量");
            }
            if (Integer.valueOf(1).equals(lockedExisting.getIsDefault())) {
                if (values.visible() != 0 || values.status() != 1) {
                    throw invalidParam("隐藏默认赛道必须保持 visible=0 且 status=1");
                }
            }
            if (!TrackTopicMode.PRESET_TOPICS.equals(values.topicMode())
                    && topicMapper.countEnabledByTrack(lockedExisting.getId()) > 0) {
                throw invalidState("赛道下已有启用固定赛题，不能切换为非 PRESET_TOPICS 内容模式");
            }
            if (values.visible() == 1) {
                ensureVisibleNameAvailable(
                        lockedExisting.getEditionId(), values.trackName(), lockedExisting.getId()
                );
            }
            LocalDateTime now = LocalDateTime.now(BUSINESS_ZONE);
            int updated;
            try {
                updated = trackMapper.update(null,
                        Wrappers.<ContestTrackDO>lambdaUpdate()
                                .eq(ContestTrackDO::getId, lockedExisting.getId())
                                .eq(ContestTrackDO::getVersion, request.getVersion())
                                .set(ContestTrackDO::getTrackName, values.trackName())
                                .set(ContestTrackDO::getTrackDescription, values.trackDescription())
                                .set(ContestTrackDO::getTopicMode, values.topicMode().name())
                                .set(ContestTrackDO::getSingleTopicTitle, values.singleTopicTitle())
                                .set(ContestTrackDO::getSingleTopicDescription,
                                        values.singleTopicDescription())
                                .set(ContestTrackDO::getMaxTeams, values.maxTeams())
                                .set(ContestTrackDO::getStatus, values.status())
                                .set(ContestTrackDO::getVisible, values.visible())
                                .set(ContestTrackDO::getSortOrder, values.sortOrder())
                                .set(ContestTrackDO::getUpdatedAt, now)
                                .set(ContestTrackDO::getUpdatedBy, operatorId)
                                .set(ContestTrackDO::getVersion, request.getVersion() + 1)
                );
            } catch (DuplicateKeyException exception) {
                throw duplicateTrackName();
            }
            if (updated != 1) {
                throw versionConflict();
            }
            auditService.record(operatorId, "TRACK_UPDATE", Map.of(
                    "edition_id", String.valueOf(lockedExisting.getEditionId()),
                    "track_id", String.valueOf(lockedExisting.getId()),
                    "topic_mode", values.topicMode().name(),
                    "version", request.getVersion() + 1
            ));
            return new ContestTrackVersionVO(
                    String.valueOf(lockedExisting.getId()), request.getVersion() + 1
            );
        });
    }

    /** 事务内新增固定赛题，并再次确认赛道仍在当前可编辑状态。 */
    private ContestTopicVersionVO doCreateTopic(
            ContestTrackDO track,
            String topicCode,
            String topicName,
            String topicDescription,
            int sortOrder,
            Long operatorId
    ) {
        return transactionTemplate.execute(status -> {
            ContestTrackDO lockedTrack = trackMapper.selectByIdForUpdate(track.getId());
            if (lockedTrack == null) {
                throw notFound("赛道不存在");
            }
            requireNoSubmittedRegistration(lockedTrack.getEditionId());
            requireNoWorkData(lockedTrack.getEditionId());
            if (!TrackTopicMode.PRESET_TOPICS.name().equals(lockedTrack.getTopicMode())
                    || !Integer.valueOf(1).equals(lockedTrack.getStatus())) {
                throw invalidState("只有启用的 PRESET_TOPICS 赛道可以配置固定赛题");
            }
            ensureTopicCodeAvailable(lockedTrack.getId(), topicCode, null);
            LocalDateTime now = LocalDateTime.now(BUSINESS_ZONE);
            ContestTopicDO entity = new ContestTopicDO();
            entity.setTrackId(lockedTrack.getId());
            entity.setTopicName(topicName);
            entity.setTopicCode(topicCode);
            entity.setTopicDescription(topicDescription);
            entity.setStatus(1);
            entity.setSortOrder(sortOrder);
            entity.setCreatedAt(now);
            entity.setCreatedBy(operatorId);
            entity.setUpdatedAt(now);
            entity.setUpdatedBy(operatorId);
            entity.setDeleted(0);
            entity.setVersion(0);
            try {
                if (topicMapper.insert(entity) != 1) {
                    throw new IllegalStateException("固定赛题创建失败");
                }
            } catch (DuplicateKeyException exception) {
                throw duplicateTopicCode();
            }
            auditService.record(operatorId, "TOPIC_CREATE", Map.of(
                    "track_id", String.valueOf(lockedTrack.getId()),
                    "topic_id", String.valueOf(entity.getId()),
                    "topic_code", topicCode
            ));
            return new ContestTopicVersionVO(String.valueOf(entity.getId()), 0);
        });
    }

    /**
     * 事务内修改固定赛题。
     *
     * <p>报名提交后只允许改文字/排序，不允许改启用状态，防止已经报名的队伍看到不一致的题目集合；
     * 启用题目时还要排除自身后检查编码唯一性。</p>
     */
    private ContestTopicVersionVO doUpdateTopic(
            ContestTrackDO track,
            ContestTopicDO existing,
            ContestTopicUpdateRequest request,
            Long operatorId
    ) {
        return transactionTemplate.execute(txStatus -> {
            ContestTrackDO lockedTrack = trackMapper.selectByIdForUpdate(track.getId());
            if (lockedTrack == null) {
                throw notFound("赛道不存在");
            }
            if (!Objects.equals(existing.getVersion(), request.getVersion())) {
                throw versionConflict();
            }
            requireNoWorkData(lockedTrack.getEditionId());
            boolean hasSubmittedRegistration = hasSubmittedRegistration(lockedTrack.getEditionId());
            if (hasSubmittedRegistration
                    && request.getStatus() != null
                    && !Objects.equals(request.getStatus(), existing.getStatus())) {
                throw invalidState("报名提交后不能新增、启用或停用固定赛题");
            }
            String topicCode = request.getTopicCode() == null
                    ? existing.getTopicCode()
                    : requiredText(request.getTopicCode(), "topic_code", 32);
            String topicName = request.getTopicName() == null
                    ? existing.getTopicName()
                    : requiredText(request.getTopicName(), "topic_name", 128);
            String topicDescription = request.getTopicDescription() == null
                    ? existing.getTopicDescription()
                    : optionalText(request.getTopicDescription(), 512);
            int status = request.getStatus() == null ? existing.getStatus() : request.getStatus();
            int sortOrder = request.getSortOrder() == null
                    ? existing.getSortOrder()
                    : request.getSortOrder();
            if (status == 1) {
                ensureTopicCodeAvailable(lockedTrack.getId(), topicCode, existing.getId());
            }
            LocalDateTime now = LocalDateTime.now(BUSINESS_ZONE);
            int updated;
            try {
                updated = topicMapper.update(null,
                        Wrappers.<ContestTopicDO>lambdaUpdate()
                                .eq(ContestTopicDO::getId, existing.getId())
                                .eq(ContestTopicDO::getVersion, request.getVersion())
                                .set(ContestTopicDO::getTopicCode, topicCode)
                                .set(ContestTopicDO::getTopicName, topicName)
                                .set(ContestTopicDO::getTopicDescription, topicDescription)
                                .set(ContestTopicDO::getStatus, status)
                                .set(ContestTopicDO::getSortOrder, sortOrder)
                                .set(ContestTopicDO::getUpdatedAt, now)
                                .set(ContestTopicDO::getUpdatedBy, operatorId)
                                .set(ContestTopicDO::getVersion, request.getVersion() + 1)
                );
            } catch (DuplicateKeyException exception) {
                throw duplicateTopicCode();
            }
            if (updated != 1) {
                throw versionConflict();
            }
            auditService.record(operatorId, "TOPIC_UPDATE", Map.of(
                    "track_id", String.valueOf(lockedTrack.getId()),
                    "topic_id", String.valueOf(existing.getId()),
                    "topic_code", topicCode,
                    "version", request.getVersion() + 1
            ));
            return new ContestTopicVersionVO(
                    String.valueOf(existing.getId()), request.getVersion() + 1
            );
        });
    }

    /** 校验创建赛道的字段组合，并把请求转换成统一的 TrackValues。 */
    private TrackValues validateCreateValues(ContestTrackCreateRequest request) {
        String trackName = requiredText(request.getTrackName(), "track_name", 128);
        String trackDescription = optionalText(request.getTrackDescription(), 500);
        TrackTopicMode mode = parseMode(request.getTopicMode());
        String singleTitle = optionalText(request.getSingleTopicTitle(), 128);
        String singleDescription = optionalText(request.getSingleTopicDescription(), 512);
        validateContentMode(mode, singleTitle, singleDescription);
        Integer maxTeams = request.getMaxTeams();
        if (maxTeams != null && maxTeams <= 0) {
            throw invalidParam("max_teams 必须大于 0 或为空");
        }
        int visible = request.getVisible() == null ? 1 : request.getVisible();
        if (visible != 0 && visible != 1) {
            throw invalidParam("visible 只能为 0 或 1");
        }
        int sortOrder = request.getSortOrder() == null ? 0 : request.getSortOrder();
        if (sortOrder < 0) {
            throw invalidParam("sort_order 不能小于 0");
        }
        return new TrackValues(
                trackName, trackDescription, mode, singleTitle, singleDescription,
                maxTeams, 1, visible, sortOrder
        );
    }

    /**
     * 把编辑请求与数据库原值合并成最终赛道状态。
     *
     * <p>maxTeams 使用 maxTeamsPresent 而不是简单判 null，才能区分“没传”与“显式清空上限”。</p>
     */
    private TrackValues mergeTrackValues(
            ContestTrackDO existing,
            ContestTrackUpdateRequest request
    ) {
        String trackName = request.getTrackName() == null
                ? existing.getTrackName()
                : requiredText(request.getTrackName(), "track_name", 128);
        String trackDescription = request.getTrackDescription() == null
                ? existing.getTrackDescription()
                : optionalText(request.getTrackDescription(), 500);
        TrackTopicMode mode = request.getTopicMode() == null
                ? parseMode(existing.getTopicMode())
                : parseMode(request.getTopicMode());
        String singleTitle = request.getSingleTopicTitle() == null
                ? existing.getSingleTopicTitle()
                : optionalText(request.getSingleTopicTitle(), 128);
        String singleDescription = request.getSingleTopicDescription() == null
                ? existing.getSingleTopicDescription()
                : optionalText(request.getSingleTopicDescription(), 512);
        validateContentMode(mode, singleTitle, singleDescription);
        Integer maxTeams = !request.isMaxTeamsPresent()
                ? existing.getMaxTeams()
                : request.getMaxTeams();
        if (maxTeams != null && maxTeams <= 0) {
            throw invalidParam("max_teams 必须大于 0 或为空");
        }
        int status = request.getStatus() == null ? existing.getStatus() : request.getStatus();
        int visible = request.getVisible() == null ? existing.getVisible() : request.getVisible();
        if (status != 0 && status != 1) {
            throw invalidParam("status 只能为 0 或 1");
        }
        if (visible != 0 && visible != 1) {
            throw invalidParam("visible 只能为 0 或 1");
        }
        int sortOrder = request.getSortOrder() == null
                ? existing.getSortOrder()
                : request.getSortOrder();
        if (sortOrder < 0) {
            throw invalidParam("sort_order 不能小于 0");
        }
        return new TrackValues(
                trackName, trackDescription, mode, singleTitle, singleDescription,
                maxTeams, status, visible, sortOrder
        );
    }

    /** 校验赛道内容模式与统一主题字段是否匹配。 */
    private void validateContentMode(
            TrackTopicMode mode,
            String singleTitle,
            String singleDescription
    ) {
        switch (mode) {
            case SINGLE_TOPIC -> {
                if (singleTitle == null) {
                    throw invalidParam("SINGLE_TOPIC 必须配置 single_topic_title");
                }
            }
            case NO_TOPIC, PRESET_TOPICS, SELF_PROPOSED -> {
                if (singleTitle != null || singleDescription != null) {
                    throw invalidParam(mode.name() + " 不能配置统一主题");
                }
            }
        }
    }

    /** 检查同一届次下是否已有同名可见且启用的赛道；编辑时可排除自身。 */
    private void ensureVisibleNameAvailable(
            Long editionId,
            String trackName,
            Long excludedId
    ) {
        var wrapper = Wrappers.<ContestTrackDO>lambdaQuery()
                .eq(ContestTrackDO::getEditionId, editionId)
                .eq(ContestTrackDO::getTrackName, trackName)
                .eq(ContestTrackDO::getStatus, 1)
                .eq(ContestTrackDO::getVisible, 1)
                .eq(ContestTrackDO::getDeleted, 0);
        if (excludedId != null) {
            wrapper.ne(ContestTrackDO::getId, excludedId);
        }
        if (trackMapper.selectCount(wrapper) > 0) {
            throw duplicateTrackName();
        }
    }

    /** 检查同一赛道内启用题目的编码是否重复。 */
    private void ensureTopicCodeAvailable(Long trackId, String topicCode, Long excludedId) {
        long count = excludedId == null
                ? topicMapper.countEnabledByCode(trackId, topicCode)
                : topicMapper.countEnabledByCodeExcluding(trackId, topicCode, excludedId);
        if (count > 0) {
            throw duplicateTopicCode();
        }
    }

    /** 已归档或公示结束的届次进入只读状态，不能再修改赛道/题目配置。 */
    private void ensureEditable(ContestEditionDO edition) {
        EditionStatus status = EditionStatus.fromDatabaseValue(edition.getStatus());
        LocalDateTime now = LocalDateTime.now(BUSINESS_ZONE);
        if (status == EditionStatus.ARCHIVED
                || (edition.getPublishEnd() != null && now.isAfter(edition.getPublishEnd()))) {
            throw invalidState("届次已只读，不能修改赛道或固定赛题");
        }
    }

    /**
     * 判断是否已有已提交报名，并对最早报名记录加 `FOR UPDATE` 锁。
     *
     * <p>没有报名数据时返回 false；有数据时返回 true，同时锁住那条记录，使并发配置修改
     * 在同一届次上串行执行。这里只读报名记录，不会修改报名业务数据。</p>
     */
    private boolean hasSubmittedRegistration(Long editionId) {
        return teamMapper.selectFirstRegistrationIdForUpdate(editionId) != null;
    }

    /** 报名一旦提交，赛道和固定赛题的新增入口关闭，避免已有队伍引用不到配置。 */
    private void requireNoSubmittedRegistration(Long editionId) {
        if (hasSubmittedRegistration(editionId)) {
            throw invalidState("报名提交后不能新增赛道或固定赛题");
        }
    }

    /** 已有作品数据时，整届次的赛道/题目结构冻结。 */
    private void requireNoWorkData(Long editionId) {
        if (workSubmissionMapper.countByEdition(editionId) > 0) {
            throw invalidState("该届次已有作品数据，赛道和固定赛题配置已冻结");
        }
    }

    /** 更新赛道时若已有作品数据，只允许改非内容配置字段。 */
    private void requireWorkContentEditable(
            Long editionId,
            ContestTrackUpdateRequest request
    ) {
        if (workSubmissionMapper.countByEdition(editionId) > 0
                && (request.getTopicMode() != null
                || request.getSingleTopicTitle() != null
                || request.getSingleTopicDescription() != null)) {
            throw invalidState("该届次已有作品数据，赛道内容配置已冻结");
        }
    }

    /** 读取届次，不存在时返回 404。 */
    private ContestEditionDO requireEdition(Long editionId) {
        ContestEditionDO edition = editionId == null ? null : editionMapper.selectById(editionId);
        if (edition == null) {
            throw notFound("届次不存在");
        }
        return edition;
    }

    /** 读取赛道，不存在时返回 404。 */
    private ContestTrackDO requireTrack(Long trackId) {
        ContestTrackDO track = trackId == null ? null : trackMapper.selectById(trackId);
        if (track == null) {
            throw notFound("赛道不存在");
        }
        return track;
    }

    /** 读取固定赛题，不存在时返回 404。 */
    private ContestTopicDO requireTopic(Long topicId) {
        ContestTopicDO topic = topicId == null ? null : topicMapper.selectById(topicId);
        if (topic == null) {
            throw notFound("固定赛题不存在");
        }
        return topic;
    }

    /** 构造创建赛道的幂等请求指纹。 */
    private Map<String, Object> trackFingerprint(Long editionId, TrackValues values) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("edition_id", String.valueOf(editionId));
        result.put("track_name", values.trackName());
        result.put("track_description", values.trackDescription());
        result.put("topic_mode", values.topicMode().name());
        result.put("single_topic_title", values.singleTopicTitle());
        result.put("single_topic_description", values.singleTopicDescription());
        result.put("max_teams", values.maxTeams());
        result.put("visible", values.visible());
        result.put("sort_order", values.sortOrder());
        return result;
    }

    /** 构造修改赛道的幂等请求指纹，包含 max_teams_present 以区分清空与未传。 */
    private Map<String, Object> updateFingerprint(Long trackId, ContestTrackUpdateRequest request) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("track_id", String.valueOf(trackId));
        result.put("version", request.getVersion());
        result.put("track_name", request.getTrackName());
        result.put("track_description", request.getTrackDescription());
        result.put("topic_mode", request.getTopicMode());
        result.put("single_topic_title", request.getSingleTopicTitle());
        result.put("single_topic_description", request.getSingleTopicDescription());
        result.put("max_teams_present", request.isMaxTeamsPresent());
        result.put("max_teams", request.getMaxTeams());
        result.put("status", request.getStatus());
        result.put("visible", request.getVisible());
        result.put("sort_order", request.getSortOrder());
        return result;
    }

    /** 防止空 PATCH 请求；至少要有一个字段发生变化。 */
    private void requireTrackChange(ContestTrackUpdateRequest request) {
        if (request.getTrackName() == null
                && request.getTrackDescription() == null
                && request.getTopicMode() == null
                && request.getSingleTopicTitle() == null
                && request.getSingleTopicDescription() == null
                && !request.isMaxTeamsPresent()
                && request.getStatus() == null
                && request.getVisible() == null
                && request.getSortOrder() == null) {
            throw invalidParam("至少提交一个需要修改的赛道字段");
        }
    }

    /** 防止空 PATCH 修改固定赛题。 */
    private void requireTopicChange(ContestTopicUpdateRequest request) {
        if (request.getTopicCode() == null
                && request.getTopicName() == null
                && request.getTopicDescription() == null
                && request.getStatus() == null
                && request.getSortOrder() == null) {
            throw invalidParam("至少提交一个需要修改的固定赛题字段");
        }
    }

    /** 解析赛道内容模式。 */
    private TrackTopicMode parseMode(String value) {
        try {
            return TrackTopicMode.parse(value);
        } catch (IllegalArgumentException exception) {
            throw invalidParam(exception.getMessage());
        }
    }

    /** 校验必填字符串。 */
    private String requiredText(String value, String field, int maxLength) {
        String normalized = trimToNull(value);
        if (normalized == null || normalized.length() > maxLength) {
            throw invalidParam(field + " 长度必须为 1-" + maxLength);
        }
        return normalized;
    }

    /** 校验可选字符串并把空白转成 null。 */
    private String optionalText(String value, int maxLength) {
        String normalized = trimToNull(value);
        if (normalized != null && normalized.length() > maxLength) {
            throw invalidParam("字段长度不能超过 " + maxLength);
        }
        return normalized;
    }

    /** 空白转 null。 */
    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** 校验版本号。 */
    private void requireVersion(Integer version) {
        if (version == null || version < 0) {
            throw invalidParam("version 必须为非负整数");
        }
    }

    /** 校验必填幂等键。 */
    private void requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
    }

    /** 通过公共幂等服务执行写操作。 */
    private <T> T executeIdempotently(
            Long operatorId,
            String operation,
            String idempotencyKey,
            Object fingerprint,
            Class<T> resultType,
            Supplier<T> action
    ) {
        return idempotencyService.execute(
                new IdempotencyScope(IdempotencyScope.PrincipalType.USER, String.valueOf(operatorId)),
                operation, idempotencyKey, fingerprint, IDEMPOTENCY_TTL, resultType, action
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

    /** 构造同名可见赛道冲突。 */
    private BizException duplicateTrackName() {
        return new BizException(
                ErrorCode.DUPLICATE_RELATION.getCode(),
                "同一届次下已存在同名可见赛道"
        );
    }

    /** 构造固定赛题编码冲突。 */
    private BizException duplicateTopicCode() {
        return new BizException(
                ErrorCode.DUPLICATE_RELATION.getCode(),
                "同一赛道下已存在相同编码的启用固定赛题"
        );
    }

    /** 构造乐观锁版本冲突。 */
    private BizException versionConflict() {
        return new BizException(
                ErrorCode.BUSINESS_CONFLICT.getCode(),
                "数据已被他人修改，请刷新后重试"
        );
    }

    /** 构造状态不允许的错误。 */
    private BizException invalidState(String message) {
        return new BizException(ErrorCode.INVALID_STATE_TRANSITION.getCode(), message);
    }

    /** 构造参数错误。 */
    private BizException invalidParam(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    /** 构造资源不存在错误。 */
    private BizException notFound(String message) {
        return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), message);
    }

    /**
     * 赛道校验后的中间值对象。
     *
     * <p>它让“字段解析/默认值合并”和“事务内写数据库”分开，避免真正落库时还混着 null 语义。</p>
     */
    private record TrackValues(
            String trackName,
            String trackDescription,
            TrackTopicMode topicMode,
            String singleTopicTitle,
            String singleTopicDescription,
            Integer maxTeams,
            int status,
            int visible,
            int sortOrder
    ) {
    }
}
