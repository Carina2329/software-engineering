package com.campus.contest.module.team.support.service;

import com.campus.contest.module.team.support.model.TrackQuotaReservation;

/**
 * 赛道名额占用服务接口：在调用方事务内占用赛道名额并支持幂等释放。
 */
public interface TrackQuotaService {

    TrackQuotaReservation occupy(
            Long registrationId,
            Long editionId,
            Long trackId
    );

    void release(Long registrationId);
}
