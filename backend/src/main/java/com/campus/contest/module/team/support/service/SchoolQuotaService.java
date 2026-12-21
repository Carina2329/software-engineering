package com.campus.contest.module.team.support.service;

import com.campus.contest.module.team.support.model.SchoolQuotaReservation;

/**
 * 学校名额占用服务接口：在调用方事务内占用名额并支持幂等释放。
 */
public interface SchoolQuotaService {

    SchoolQuotaReservation occupy(
            Long registrationId,
            Long editionId,
            Long schoolId
    );

    void release(Long registrationId);
}
