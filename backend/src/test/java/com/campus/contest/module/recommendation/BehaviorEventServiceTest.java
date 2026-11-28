package com.campus.contest.module.recommendation;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestDO;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.recommendation.dto.ContestBehaviorEvent;
import com.campus.contest.module.recommendation.dto.ContestDetailViewedRequest;
import com.campus.contest.module.recommendation.service.BehaviorEventPublisher;
import com.campus.contest.module.recommendation.service.BehaviorEventService;
import com.campus.contest.module.recommendation.support.RecommendationRedisStore;
import com.campus.contest.module.recommendation.support.RecommendationRedisStore.IngestState;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BehaviorEventServiceTest {

    private static final Long USER_ID = 21L;
    private static final Long CONTEST_ID = 88L;

    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private ContestAuthorizationService contestAuthorizationService;
    @Mock
    private ContestAccessMapper contestAccessMapper;
    @Mock
    private RecommendationRedisStore redisStore;
    @Mock
    private BehaviorEventPublisher publisher;

    private BehaviorEventService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(
                Instant.parse("2026-11-28T12:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );
        service = new BehaviorEventService(
                currentUserProvider,
                contestAuthorizationService,
                contestAccessMapper,
                redisStore,
                publisher,
                clock
        );
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
    }

    @Test
    @DisplayName("EP-100 可见竞赛上报成功：先 pending，再写最近系列，最后标记 sent")
    void visibleContestIsPublished() {
        stubVisibleContest(contest("PROGRAMMING"));
        when(redisStore.beginIngest("event-1")).thenReturn(IngestState.PENDING);

        service.recordContestDetailViewed(request("event-1", String.valueOf(CONTEST_ID)));

        ArgumentCaptor<ContestBehaviorEvent> captor =
                ArgumentCaptor.forClass(ContestBehaviorEvent.class);
        verify(publisher).publish(anyLong(), captor.capture());
        ContestBehaviorEvent event = captor.getValue();
        assertThat(event.eventId()).isEqualTo("event-1");
        assertThat(event.eventType()).isEqualTo(BehaviorEventService.EVENT_TYPE);
        assertThat(event.userId()).isEqualTo("21");
        assertThat(event.contestId()).isEqualTo("88");
        assertThat(event.category()).isEqualTo("PROGRAMMING");
        assertThat(event.occurredAt().toString()).isEqualTo("2026-11-28T20:00+08:00");

        var ordered = inOrder(redisStore);
        ordered.verify(redisStore).markLastContest(USER_ID, CONTEST_ID);
        ordered.verify(redisStore).markSent("event-1");
    }

    @Test
    @DisplayName("EP-100 竞赛不可见返回 404，且不写 Redis、不投递")
    void invisibleContestIsRejected() {
        when(contestAuthorizationService.currentAccessCriteria())
                .thenReturn(new ContestAccessCriteria());
        when(contestAccessMapper.selectContestById(any())).thenReturn(null);

        assertThatThrownBy(() -> service.recordContestDetailViewed(
                request("event-1", String.valueOf(CONTEST_ID))))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode()));
        verify(redisStore, never()).beginIngest(any());
        verify(publisher, never()).publish(anyLong(), any());
    }

    @Test
    @DisplayName("EP-100 可见性查询按 contestId 走统一访问条件，草稿与未授权届次由该条件返回空")
    void visibilityUsesContestAccessCriteria() {
        when(contestAuthorizationService.currentAccessCriteria())
                .thenReturn(new ContestAccessCriteria());
        when(contestAccessMapper.selectContestById(any())).thenReturn(null);

        assertThatThrownBy(() -> service.recordContestDetailViewed(
                request("event-1", String.valueOf(CONTEST_ID))))
                .isInstanceOf(BizException.class);

        ArgumentCaptor<ContestAccessCriteria> captor =
                ArgumentCaptor.forClass(ContestAccessCriteria.class);
        verify(contestAccessMapper).selectContestById(captor.capture());
        assertThat(captor.getValue().getContestId()).isEqualTo(CONTEST_ID);
    }

    @Test
    @DisplayName("EP-100 已 sent 的 event_id 幂等返回，但仍刷新最近浏览系列")
    void sentEventIsIdempotentAndRefreshesLastContest() {
        stubVisibleContest(contest("PROGRAMMING"));
        when(redisStore.beginIngest("event-1")).thenReturn(IngestState.SENT);

        service.recordContestDetailViewed(request("event-1", String.valueOf(CONTEST_ID)));

        verify(publisher, never()).publish(anyLong(), any());
        verify(redisStore).markLastContest(USER_ID, CONTEST_ID);
        verify(redisStore, never()).markSent("event-1");
    }

    @Test
    @DisplayName("EP-100 Kafka 失败保留 pending，返回 50004 且不标记 sent")
    void kafkaFailureKeepsPending() {
        stubVisibleContest(contest("PROGRAMMING"));
        when(redisStore.beginIngest("event-1")).thenReturn(IngestState.PENDING);
        doThrow(new BizException(
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode(),
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getMessage()
        )).when(publisher).publish(anyLong(), any());

        assertThatThrownBy(() -> service.recordContestDetailViewed(
                request("event-1", String.valueOf(CONTEST_ID))))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(
                                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode()));
        verify(redisStore, never()).markSent("event-1");
        verify(redisStore, never()).markLastContest(anyLong(), anyLong());
    }

    @Test
    @DisplayName("EP-100 最近系列写失败时 event 仍为 pending，重试可补齐")
    void lastContestFailureKeepsEventPending() {
        stubVisibleContest(contest("PROGRAMMING"));
        when(redisStore.beginIngest("event-1")).thenReturn(IngestState.PENDING);
        doThrow(new BizException(
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode(),
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getMessage()
        )).when(redisStore).markLastContest(anyLong(), anyLong());

        assertThatThrownBy(() -> service.recordContestDetailViewed(
                request("event-1", String.valueOf(CONTEST_ID))))
                .isInstanceOf(BizException.class);
        verify(redisStore, never()).markSent("event-1");
    }

    @Test
    @DisplayName("EP-100 event_id 非法返回 400")
    void invalidEventIdIsRejected() {
        assertThatThrownBy(() -> service.recordContestDetailViewed(
                request("bad event id", String.valueOf(CONTEST_ID))))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("EP-100 未分类竞赛仍上报事件，但不写最近浏览系列")
    void unclassifiedContestDoesNotRememberLastContest() {
        stubVisibleContest(contest(null));
        when(redisStore.beginIngest("event-1")).thenReturn(IngestState.PENDING);

        service.recordContestDetailViewed(request("event-1", String.valueOf(CONTEST_ID)));

        ArgumentCaptor<ContestBehaviorEvent> captor =
                ArgumentCaptor.forClass(ContestBehaviorEvent.class);
        verify(publisher).publish(anyLong(), captor.capture());
        assertThat(captor.getValue().category()).isNull();
        verify(redisStore, never()).markLastContest(anyLong(), anyLong());
    }

    private void stubVisibleContest(ContestDO contest) {
        when(contestAuthorizationService.currentAccessCriteria())
                .thenReturn(new ContestAccessCriteria());
        when(contestAccessMapper.selectContestById(any())).thenReturn(contest);
    }

    private ContestDetailViewedRequest request(String eventId, String contestId) {
        ContestDetailViewedRequest request = new ContestDetailViewedRequest();
        request.setEventId(eventId);
        request.setContestId(contestId);
        return request;
    }

    private ContestDO contest(String category) {
        ContestDO contest = new ContestDO();
        contest.setId(CONTEST_ID);
        contest.setContestName("程序设计竞赛");
        contest.setCategory(category);
        return contest;
    }
}
