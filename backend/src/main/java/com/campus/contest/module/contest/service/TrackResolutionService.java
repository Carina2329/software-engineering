package com.campus.contest.module.contest.service;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.model.ResolvedTrack;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 报名时的赛道解析器。
 *
 * <p>根据届次当前可见赛道和请求中的 track_id，决定最终报名落入哪条赛道：
 * 多条可见赛道必须显式选择；仅一条时请求可省略但若传了必须匹配；没有任何可见赛道时
 * 只能使用创建届次时自动生成的隐藏默认赛道。</p>
 */
@Service
@RequiredArgsConstructor
public class TrackResolutionService {

    /** 查询届次下的赛道配置。 */
    private final ContestTrackMapper trackMapper;

    /** 解析并返回可用于报名的赛道，同时计算是否属于隐藏默认赛道。 */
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

    /** 把赛道实体转换成解析结果；占用数缺失时按 0 处理。 */
    private ResolvedTrack from(ContestTrackDO track, boolean defaultTrack) {
        return new ResolvedTrack(
                track.getId(),
                track.getTrackName(),
                track.getMaxTeams(),
                track.getOccupiedCount() == null ? 0 : track.getOccupiedCount(),
                defaultTrack
        );
    }

    /** 返回参数非法异常。 */
    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    /** 返回业务冲突异常，表示配置状态与本次选择不匹配。 */
    private BizException conflict(String message) {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), message);
    }
}
