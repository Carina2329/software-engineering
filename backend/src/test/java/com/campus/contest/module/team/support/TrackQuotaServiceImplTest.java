package com.campus.contest.module.team.support;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper.TrackRegistrationRow;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper.TrackRow;
import com.campus.contest.module.team.support.service.impl.TrackQuotaServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 赛道名额占用、释放和幂等。
 *
 * <p>验证方式：JUnit 5 + Mockito + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
@ExtendWith(MockitoExtension.class)
class TrackQuotaServiceImplTest {

    private static final Long REGISTRATION_ID = 700L;
    private static final Long EDITION_ID = 31L;
    private static final Long TRACK_ID = 501L;

    @Mock
    private RegistrationSupportMapper supportMapper;

    private TrackQuotaServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new TrackQuotaServiceImpl(supportMapper);
    }

    @Test
    void limitedTrackOccupiesOnce() {
        when(supportMapper.selectTrackRegistrationForUpdate(REGISTRATION_ID))
                .thenReturn(registration(0));
        when(supportMapper.selectTrackForUpdate(TRACK_ID, EDITION_ID))
                .thenReturn(track(2, 1));
        when(supportMapper.incrementTrackQuota(TRACK_ID)).thenReturn(1);
        when(supportMapper.updateTrackQuotaHeld(REGISTRATION_ID, 1)).thenReturn(1);

        var result = service.occupy(REGISTRATION_ID, EDITION_ID, TRACK_ID);

        assertThat(result.held()).isTrue();
        assertThat(result.occupiedCount()).isEqualTo(2);
        verify(supportMapper).incrementTrackQuota(TRACK_ID);
    }

    @Test
    void repeatedOccupyDoesNotIncrementTwice() {
        when(supportMapper.selectTrackRegistrationForUpdate(REGISTRATION_ID))
                .thenReturn(registration(1));
        when(supportMapper.selectTrackForUpdate(TRACK_ID, EDITION_ID))
                .thenReturn(track(2, 1));

        var result = service.occupy(REGISTRATION_ID, EDITION_ID, TRACK_ID);

        assertThat(result.held()).isTrue();
        verify(supportMapper, never()).incrementTrackQuota(TRACK_ID);
    }

    @Test
    void fullTrackRejectsWithoutUpdatingRegistration() {
        when(supportMapper.selectTrackRegistrationForUpdate(REGISTRATION_ID))
                .thenReturn(registration(0));
        when(supportMapper.selectTrackForUpdate(TRACK_ID, EDITION_ID))
                .thenReturn(track(1, 1));

        assertThatThrownBy(() -> service.occupy(REGISTRATION_ID, EDITION_ID, TRACK_ID))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(supportMapper, never()).incrementTrackQuota(TRACK_ID);
    }

    @Test
    void repeatedReleaseDecrementsOnlyOnce() {
        when(supportMapper.selectTrackRegistrationForUpdate(REGISTRATION_ID))
                .thenReturn(registration(0));

        service.release(REGISTRATION_ID);

        verify(supportMapper, never()).decrementTrackQuota(TRACK_ID);
    }

    @Test
    void heldReleaseDecrementsTrackAndClearsFlag() {
        when(supportMapper.selectTrackRegistrationForUpdate(REGISTRATION_ID))
                .thenReturn(registration(1));
        when(supportMapper.selectTrackForUpdate(TRACK_ID, EDITION_ID))
                .thenReturn(track(2, 1));
        when(supportMapper.decrementTrackQuota(TRACK_ID)).thenReturn(1);
        when(supportMapper.updateTrackQuotaHeld(REGISTRATION_ID, 0)).thenReturn(1);

        service.release(REGISTRATION_ID);

        verify(supportMapper).decrementTrackQuota(TRACK_ID);
        verify(supportMapper).updateTrackQuotaHeld(REGISTRATION_ID, 0);
    }

    private TrackRegistrationRow registration(int held) {
        return new TrackRegistrationRow(
                REGISTRATION_ID,
                100L,
                EDITION_ID,
                TRACK_ID,
                held
        );
    }

    private TrackRow track(int maxTeams, int occupiedCount) {
        return new TrackRow(
                TRACK_ID,
                EDITION_ID,
                "算法赛道",
                maxTeams,
                occupiedCount,
                1
        );
    }
}
