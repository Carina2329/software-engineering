package com.campus.contest.module.contest;

import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.dto.ContestTopicCreateRequest;
import com.campus.contest.module.contest.dto.ContestTrackCreateRequest;
import com.campus.contest.module.contest.dto.ContestTrackUpdateRequest;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.entity.ContestTopicDO;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.mapper.ContestTopicMapper;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.contest.service.impl.ContestTrackServiceImpl;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContestTrackServiceImplTest {

    private static final Long OPERATOR_ID = 9L;
    private static final Long EDITION_ID = 31L;

    @Mock
    private ContestTrackMapper trackMapper;
    @Mock
    private ContestTopicMapper topicMapper;
    @Mock
    private ContestEditionMapper editionMapper;
    @Mock
    private ContestAccessMapper accessMapper;
    @Mock
    private ContestAuthorizationService authorizationService;
    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private ContestAuditService auditService;

    private ContestTrackServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ContestTrackServiceImpl(
                trackMapper,
                topicMapper,
                editionMapper,
                accessMapper,
                authorizationService,
                TestInfrastructure.passthroughIdempotencyService(),
                currentUserProvider,
                auditService,
                TestInfrastructure.transactionTemplate()
        );
        lenient().when(currentUserProvider.requireUserId()).thenReturn(OPERATOR_ID);
        lenient().when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        lenient().when(trackMapper.insert(any(ContestTrackDO.class))).thenReturn(1);
        lenient().when(topicMapper.insert(any(ContestTopicDO.class))).thenReturn(1);
        lenient().when(topicMapper.countEnabledByCode(any(), anyString())).thenReturn(0L);
        lenient().when(trackMapper.update(any(), any())).thenReturn(1);
        lenient().when(authorizationService.currentAccessCriteria())
                .thenReturn(new ContestAccessCriteria());
    }

    @Test
    @DisplayName("同一届次可以创建四种内容模式相互独立的赛道")
    void createsFourIndependentContentModes() {
        createTrack("赛道-NO", "NO_TOPIC", null, "key-no");
        createTrack("赛道-SINGLE", "SINGLE_TOPIC", "统一主题", "key-single");
        createTrack("赛道-PRESET", "PRESET_TOPICS", null, "key-preset");
        createTrack("赛道-SELF", "SELF_PROPOSED", null, "key-self");

        ArgumentCaptor<ContestTrackDO> captor = ArgumentCaptor.forClass(ContestTrackDO.class);
        verify(trackMapper, org.mockito.Mockito.times(4)).insert(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(ContestTrackDO::getTopicMode)
                .containsExactly("NO_TOPIC", "SINGLE_TOPIC", "PRESET_TOPICS", "SELF_PROPOSED");
    }

    @Test
    @DisplayName("SINGLE_TOPIC 必须配置统一主题")
    void rejectsSingleTopicWithoutTitle() {
        ContestTrackCreateRequest request = request("赛道-SINGLE", "SINGLE_TOPIC", null);

        assertThatThrownBy(() -> service.createTrack(EDITION_ID, request, "key-single-empty"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        verify(trackMapper, never()).insert(any(ContestTrackDO.class));
    }

    @Test
    @DisplayName("非法内容模式被拒绝")
    void rejectsUnknownContentMode() {
        ContestTrackCreateRequest request = request("赛道-非法", "PRESET_UNLIMITED", null);

        assertThatThrownBy(() -> service.createTrack(EDITION_ID, request, "key-invalid"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("SELF_PROPOSED 不能携带统一主题")
    void rejectsSelfProposedWithSingleTopic() {
        ContestTrackCreateRequest request = request("赛道-SELF", "SELF_PROPOSED", "不应存在的主题");

        assertThatThrownBy(() -> service.createTrack(EDITION_ID, request, "key-self-title"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("隐藏默认赛道不能改为可见")
    void rejectsMakingDefaultTrackVisible() {
        ContestTrackDO defaultTrack = track(600L, 0, "NO_TOPIC");
        defaultTrack.setIsDefault(1);
        defaultTrack.setVisible(0);
        when(trackMapper.selectById(600L)).thenReturn(defaultTrack);
        ContestTrackUpdateRequest request = new ContestTrackUpdateRequest();
        request.setVersion(0);
        request.setVisible(1);

        assertThatThrownBy(() -> service.updateTrack(600L, request, "key-default-visible"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        verify(trackMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("已有固定赛题的赛道不能切换为非 PRESET_TOPICS")
    void rejectsModeChangeAwayFromPresetWithTopics() {
        ContestTrackDO preset = track(601L, 1, "PRESET_TOPICS");
        when(trackMapper.selectById(601L)).thenReturn(preset);
        when(topicMapper.countEnabledByTrack(601L)).thenReturn(2L);
        ContestTrackUpdateRequest request = new ContestTrackUpdateRequest();
        request.setVersion(0);
        request.setTopicMode("SELF_PROPOSED");

        assertThatThrownBy(() -> service.updateTrack(601L, request, "key-mode-change"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode())
                                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION.getCode()));
    }

    @Test
    @DisplayName("固定赛题只能配置在 PRESET_TOPICS 赛道，并写入 track_id")
    void createsTopicOnlyOnPresetTrack() {
        ContestTrackDO track = track(601L, 1, "PRESET_TOPICS");
        when(trackMapper.selectById(601L)).thenReturn(track);
        ContestTopicCreateRequest request = new ContestTopicCreateRequest();
        request.setTopicCode("T-001");
        request.setTopicName("固定赛题一");
        request.setTopicDescription("说明");

        service.createTopic(601L, request, "key-topic");

        ArgumentCaptor<ContestTopicDO> captor = ArgumentCaptor.forClass(ContestTopicDO.class);
        verify(topicMapper).insert(captor.capture());
        assertThat(captor.getValue().getTrackId()).isEqualTo(601L);
        assertThat(captor.getValue().getEditionId()).isNull();
        assertThat(captor.getValue().getTopicCode()).isEqualTo("T-001");
        assertThat(captor.getValue().getStatus()).isEqualTo(1);
    }

    @Test
    @DisplayName("非 PRESET_TOPICS 赛道不能配置固定赛题")
    void rejectsTopicOnNonPresetTrack() {
        ContestTrackDO track = track(602L, 0, "NO_TOPIC");
        when(trackMapper.selectById(602L)).thenReturn(track);
        ContestTopicCreateRequest request = new ContestTopicCreateRequest();
        request.setTopicCode("T-002");
        request.setTopicName("不应存在");

        assertThatThrownBy(() -> service.createTopic(602L, request, "key-topic-invalid"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode())
                                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION.getCode()));
    }

    @Test
    @DisplayName("学生赛道列表只返回可见赛道，不包含隐藏默认赛道")
    void studentTrackListExcludesHiddenDefault() {
        when(accessMapper.selectEditionById(any())).thenReturn(edition());
        when(trackMapper.selectVisibleByEdition(EDITION_ID))
                .thenReturn(List.of(track(610L, 1, "NO_TOPIC")));

        var result = service.listStudentTracks(EDITION_ID);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).isDefault()).isFalse();
        verify(trackMapper, never()).selectDefaultByEdition(any());
    }

    @Test
    @DisplayName("学生读取赛道固定赛题时必须校验届次可见范围")
    void studentTopicListRequiresVisibleEdition() {
        when(trackMapper.selectById(610L))
                .thenReturn(track(610L, 1, "PRESET_TOPICS"));

        assertThatThrownBy(() -> service.listTopics(610L, false))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode()));
        verify(topicMapper, never()).selectEnabledByTrack(610L);
    }

    private void createTrack(String name, String mode, String singleTitle, String key) {
        service.createTrack(EDITION_ID, request(name, mode, singleTitle), key);
    }

    private ContestTrackCreateRequest request(String name, String mode, String singleTitle) {
        ContestTrackCreateRequest request = new ContestTrackCreateRequest();
        request.setTrackName(name);
        request.setTopicMode(mode);
        request.setSingleTopicTitle(singleTitle);
        return request;
    }

    private ContestTrackDO track(Long id, int visible, String mode) {
        ContestTrackDO track = new ContestTrackDO();
        track.setId(id);
        track.setEditionId(EDITION_ID);
        track.setTrackName("赛道-" + id);
        track.setTopicMode(mode);
        track.setStatus(1);
        track.setVisible(visible);
        track.setIsDefault(0);
        track.setOccupiedCount(0);
        track.setSortOrder(0);
        track.setVersion(0);
        return track;
    }

    private ContestEditionDO edition() {
        ContestEditionDO edition = new ContestEditionDO();
        edition.setId(EDITION_ID);
        edition.setContestId(1L);
        edition.setOwnerOrgId(10L);
        edition.setEditionName("2026 年校赛");
        edition.setYear(2026);
        edition.setLevel("SCHOOL");
        edition.setSchoolId(10L);
        edition.setStatus(1);
        edition.setVersion(0);
        return edition;
    }
}
