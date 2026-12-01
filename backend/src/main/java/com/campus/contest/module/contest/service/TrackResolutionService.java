package com.campus.contest.module.contest.service;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.model.ResolvedTrack;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class TrackResolutionService {

    private final ContestTrackMapper trackMapper;

    public ResolvedTrack resolve(Long editionId, Long requestedTrackId) {
        if (editionId == null) {
            throw invalid("届次 ID 不能为空");
        }
        List<ContestTrackDO> visibleTracks = trackMapper.selectVisibleByEdition(editionId);
        if (visibleTracks.isEmpty()) {
            ContestTrackDO defaultTrack = trackMapper.selectDefaultByEdition(editionId);
            if (defaultTrack == null || !Integer.valueOf(1).equals(defaultTrack.getStatus())) {
                throw conflict("当前届次没有可用赛道");
            }
            if (requestedTrackId != null
                    && !requestedTrackId.equals(defaultTrack.getId())) {
                throw conflict("当前届次只有隐藏默认赛道可用，不能选择其他赛道");
            }
            return from(defaultTrack, true);
        }
        if (visibleTracks.size() == 1) {
            ContestTrackDO track = visibleTracks.get(0);
            if (requestedTrackId != null && !requestedTrackId.equals(track.getId())) {
                throw conflict("当前届次只有一条可见赛道，track_id 与可用赛道不一致");
            }
            return from(track, false);
        }
        if (requestedTrackId == null) {
            throw conflict("当前届次存在多条可见赛道，必须选择 track_id");
        }
        return visibleTracks.stream()
                .filter(track -> requestedTrackId.equals(track.getId()))
                .findFirst()
                .map(track -> from(track, false))
                .orElseThrow(() -> conflict("所选赛道不存在、停用或不可见"));
    }

    private ResolvedTrack from(ContestTrackDO track, boolean defaultTrack) {
        return new ResolvedTrack(
                track.getId(),
                track.getTrackName(),
                track.getMaxTeams(),
                track.getOccupiedCount() == null ? 0 : track.getOccupiedCount(),
                defaultTrack
        );
    }

    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    private BizException conflict(String message) {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), message);
    }
}
