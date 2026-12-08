package com.campus.contest.module.contest;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.service.TrackResolutionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TrackResolutionTest {

    private static final Long EDITION_ID = 31L;

    @Mock
    private ContestTrackMapper trackMapper;

    private TrackResolutionService service;

    @BeforeEach
    void setUp() {
        service = new TrackResolutionService(trackMapper);
    }

    @Test
    void noVisibleTrackUsesHiddenDefault() {
        when(trackMapper.selectVisibleByEdition(EDITION_ID)).thenReturn(List.of());
        when(trackMapper.selectDefaultByEdition(EDITION_ID)).thenReturn(defaultTrack());

        var result = service.resolve(EDITION_ID, null);

        assertThat(result.trackId()).isEqualTo(500L);
        assertThat(result.trackName()).isEqualTo("默认赛道");
        assertThat(result.defaultTrack()).isTrue();
    }

    @Test
    void oneVisibleTrackAutoSelected() {
        when(trackMapper.selectVisibleByEdition(EDITION_ID))
                .thenReturn(List.of(track(501L, "算法赛道", 10L)));

        var result = service.resolve(EDITION_ID, null);

        assertThat(result.trackId()).isEqualTo(501L);
        assertThat(result.defaultTrack()).isFalse();
    }

    @Test
    void multipleVisibleTracksRequireTrackId() {
        when(trackMapper.selectVisibleByEdition(EDITION_ID)).thenReturn(List.of(
                track(501L, "算法赛道", 10L),
                track(502L, "产品赛道", 8L)
        ));

        assertThatThrownBy(() -> service.resolve(EDITION_ID, null))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
    }

    @Test
    void requestedVisibleTrackIsResolved() {
        when(trackMapper.selectVisibleByEdition(EDITION_ID)).thenReturn(List.of(
                track(501L, "算法赛道", 10L),
                track(502L, "产品赛道", 8L)
        ));

        var result = service.resolve(EDITION_ID, 502L);

        assertThat(result.trackId()).isEqualTo(502L);
        assertThat(result.maxTeams()).isEqualTo(8);
    }

    @Test
    void visibleTracksDisableDefaultParticipation() {
        when(trackMapper.selectVisibleByEdition(EDITION_ID))
                .thenReturn(List.of(track(501L, "算法赛道", 10L)));

        assertThatThrownBy(() -> service.resolve(EDITION_ID, 500L))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
    }

    private ContestTrackDO defaultTrack() {
        ContestTrackDO track = track(500L, "默认赛道", null);
        track.setIsDefault(1);
        track.setVisible(0);
        return track;
    }

    private ContestTrackDO track(Long id, String name, Long maxTeams) {
        ContestTrackDO track = new ContestTrackDO();
        track.setId(id);
        track.setEditionId(EDITION_ID);
        track.setTrackName(name);
        track.setMaxTeams(maxTeams == null ? null : maxTeams.intValue());
        track.setOccupiedCount(0);
        track.setStatus(1);
        track.setIsDefault(0);
        track.setVisible(1);
        return track;
    }
}
