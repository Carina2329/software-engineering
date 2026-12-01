package com.campus.contest.module.team.support.service;

import com.campus.contest.module.team.support.model.TrackQuotaReservation;

public interface TrackQuotaService {

    TrackQuotaReservation occupy(
            Long registrationId,
            Long editionId,
            Long trackId
    );

    void release(Long registrationId);
}
