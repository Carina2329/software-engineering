package com.campus.contest.module.team.support.service.impl;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper.TrackRegistrationRow;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper.TrackRow;
import com.campus.contest.module.team.support.model.TrackQuotaReservation;
import com.campus.contest.module.team.support.service.TrackQuotaService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * 赛道名额占用服务实现。
 *
 * <p>与学校名额一致，使用 {@code Propagation.MANDATORY} + 行锁 + 条件原子 UPDATE 防止超卖，
 * 并把占用快照写回团队报名；释放操作通过 track_quota_held 保证幂等。</p>
 */
@Service
@RequiredArgsConstructor
public class TrackQuotaServiceImpl implements TrackQuotaService {

    private final RegistrationSupportMapper supportMapper;

    @Override
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public TrackQuotaReservation occupy(
            Long registrationId,
            Long editionId,
            Long trackId
    ) {
        requireIds(registrationId, editionId, trackId);
        TrackRegistrationRow registration =
                supportMapper.selectTrackRegistrationForUpdate(registrationId);
        if (registration == null) {
            throw notFound("报名轮次不存在");
        }
        if (!Objects.equals(registration.editionId(), editionId)
                || !Objects.equals(registration.trackId(), trackId)) {
            throw conflict("报名轮次与届次或赛道不匹配");
        }
        TrackRow track = supportMapper.selectTrackForUpdate(trackId, editionId);
        if (track == null || !Integer.valueOf(1).equals(track.status())) {
            throw conflict("所选赛道不存在或已停用");
        }
        if (Integer.valueOf(1).equals(registration.trackQuotaHeld())) {
            return reservation(track, true);
        }
        if (track.maxTeams() == null) {
            return reservation(track, false);
        }
        int occupied = track.occupiedCount() == null ? 0 : track.occupiedCount();
        if (occupied >= track.maxTeams()) {
            throw conflict("所选赛道名额已满");
        }
        if (supportMapper.incrementTrackQuota(trackId) != 1) {
            throw conflict("所选赛道名额已满");
        }
        if (supportMapper.updateTrackQuotaHeld(registrationId, 1) != 1) {
            throw conflict("报名轮次赛道名额状态已变化");
        }
        return new TrackQuotaReservation(
                track.id(),
                track.trackName(),
                track.maxTeams(),
                occupied + 1,
                true,
                true
        );
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void release(Long registrationId) {
        if (registrationId == null) {
            throw invalid("报名轮次 ID 不能为空");
        }
        TrackRegistrationRow registration =
                supportMapper.selectTrackRegistrationForUpdate(registrationId);
        if (registration == null) {
            throw notFound("报名轮次不存在");
        }
        if (!Integer.valueOf(1).equals(registration.trackQuotaHeld())) {
            return;
        }
        if (registration.trackId() == null) {
            throw conflict("报名轮次缺少赛道快照");
        }
        TrackRow track = supportMapper.selectTrackForUpdate(
                registration.trackId(),
                registration.editionId()
        );
        if (track == null || supportMapper.decrementTrackQuota(track.id()) != 1) {
            throw conflict("赛道名额占用记录异常，无法安全释放");
        }
        if (supportMapper.updateTrackQuotaHeld(registrationId, 0) != 1) {
            throw conflict("报名轮次赛道名额状态已变化");
        }
    }

    private TrackQuotaReservation reservation(TrackRow track, boolean held) {
        return new TrackQuotaReservation(
                track.id(),
                track.trackName(),
                track.maxTeams(),
                track.occupiedCount() == null ? 0 : track.occupiedCount(),
                track.maxTeams() != null,
                held
        );
    }

    private void requireIds(Long registrationId, Long editionId, Long trackId) {
        if (registrationId == null || editionId == null || trackId == null) {
            throw invalid("报名轮次、届次和赛道不能为空");
        }
    }

    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    private BizException notFound(String message) {
        return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), message);
    }

    private BizException conflict(String message) {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), message);
    }
}
