package com.campus.contest.module.contest;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.dto.ContestTopicCreateRequest;
import com.campus.contest.module.contest.dto.ContestTopicUpdateRequest;
import com.campus.contest.module.contest.dto.ContestTrackCreateRequest;
import com.campus.contest.module.contest.dto.ContestTrackUpdateRequest;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.entity.ContestTopicDO;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.mapper.ContestTeamMapper;
import com.campus.contest.module.contest.mapper.ContestTopicMapper;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.contest.service.impl.ContestTrackServiceImpl;
import com.campus.contest.module.contest.vo.ContestTopicVO;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.apache.ibatis.builder.MapperBuilderAssistant;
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

/**
 * 单元测试赛道与固定赛题服务。
 *
 * <p>重点覆盖四种内容模式组合、报名/作品数据出现后的配置冻结、学生可见性、名额调整和版本/幂等保护。</p>
 */
@ExtendWith(MockitoExtension.class)
class ContestTrackServiceImplTest {

    private static final Long OPERATOR_ID = 9L;
    private static final Long EDITION_ID = 31L;

    @Mock
    private ContestTrackMapper trackMapper;
    @Mock
    private ContestTopicMapper topicMapper;
    @Mock
    private ContestTeamMapper teamMapper;
    @Mock
    private ContestEditionMapper editionMapper;
    @Mock
    private ContestAccessMapper accessMapper;
    @Mock
    private WorkSubmissionMapper workSubmissionMapper;
    @Mock
    private ContestAuthorizationService authorizationService;
    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private ContestAuditService auditService;

    private ContestTrackServiceImpl service;

    @BeforeAll
    static void initializeTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ContestTrackDO.class);
        TableInfoHelper.initTableInfo(assistant, ContestTopicDO.class);
    }

    @BeforeEach
    void setUp() {
        service = new ContestTrackServiceImpl(
                trackMapper,
                topicMapper,
                teamMapper,
                editionMapper,
                accessMapper,
                workSubmissionMapper,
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
        lenient().when(trackMapper.selectByIdForUpdate(any()))
                .thenAnswer(invocation -> trackMapper.selectById(invocation.getArgument(0)));
        lenient().when(teamMapper.selectFirstRegistrationIdForUpdate(any())).thenReturn(null);
        lenient().when(workSubmissionMapper.countByEdition(any())).thenReturn(0L);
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
    @DisplayName("EP-104 / EP-107 契约必填 Idempotency-Key：缺失或空白由 Service 统一返回 400")
    void createRequiresIdempotencyKey() {
        ContestTrackCreateRequest request = request("赛道-无幂等键", "NO_TOPIC", null);

        for (String key : new String[]{null, "", "   "}) {
            assertThatThrownBy(() -> service.createTrack(EDITION_ID, request, key))
                    .isInstanceOfSatisfying(BizException.class, error ->
                            assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        }
        verify(trackMapper, never()).insert(any(ContestTrackDO.class));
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

    @ParameterizedTest
    @ValueSource(strings = {"NO_TOPIC", "PRESET_TOPICS", "SELF_PROPOSED"})
    @DisplayName("SINGLE_TOPIC 可用空字符串清除主题后切换其他模式")
    void clearsSingleTopicWithEmptyStringsBeforeModeSwitch(String targetMode) {
        ContestTrackDO single = track(615L, 1, "SINGLE_TOPIC");
        single.setSingleTopicTitle("统一主题");
        single.setSingleTopicDescription("统一说明");
        when(trackMapper.selectById(615L)).thenReturn(single);
        ContestTrackUpdateRequest request = new ContestTrackUpdateRequest();
        request.setVersion(0);
        request.setTopicMode(targetMode);
        request.setSingleTopicTitle("");
        request.setSingleTopicDescription("");

        var result = service.updateTrack(615L, request, "key-clear-" + targetMode);

        assertThat(result.version()).isEqualTo(1);
        verify(trackMapper).update(any(), any());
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

    @Test
    @DisplayName("第一个报名提交后禁止新增赛道")
    void rejectsNewTrackAfterRegistration() {
        when(teamMapper.selectFirstRegistrationIdForUpdate(EDITION_ID)).thenReturn(88L);

        assertThatThrownBy(() -> createTrack("报名后新赛道", "NO_TOPIC", null, "key-frozen-create"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode())
                                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION.getCode()));
        verify(trackMapper, never()).insert(any(ContestTrackDO.class));
    }

    @Test
    @DisplayName("已有作品数据后禁止新增赛道")
    void rejectsNewTrackAfterWorkDataExists() {
        when(workSubmissionMapper.countByEdition(EDITION_ID)).thenReturn(1L);

        assertThatThrownBy(() ->
                createTrack("作品后新赛道", "NO_TOPIC", null, "key-work-frozen-create")
        ).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode())
                        .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION.getCode()));
        verify(trackMapper, never()).insert(any(ContestTrackDO.class));
    }

    @Test
    @DisplayName("已有作品数据后内容配置冻结，但赛道名额仍可调整")
    void freezesTrackContentButAllowsQuotaAfterWorkDataExists() {
        ContestTrackDO track = track(613L, 1, "NO_TOPIC");
        track.setMaxTeams(10);
        when(trackMapper.selectById(613L)).thenReturn(track);
        when(workSubmissionMapper.countByEdition(EDITION_ID)).thenReturn(1L);

        ContestTrackUpdateRequest contentChange = new ContestTrackUpdateRequest();
        contentChange.setVersion(0);
        contentChange.setTopicMode("SELF_PROPOSED");
        assertThatThrownBy(() ->
                service.updateTrack(613L, contentChange, "key-work-frozen-content")
        ).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode())
                        .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION.getCode()));

        ContestTrackUpdateRequest quotaChange = new ContestTrackUpdateRequest();
        quotaChange.setVersion(0);
        quotaChange.setMaxTeams(12);
        assertThat(service.updateTrack(
                613L, quotaChange, "key-work-quota"
        ).version()).isEqualTo(1);
    }

    @Test
    @DisplayName("已有作品数据后禁止修改固定赛题内容")
    void rejectsTopicUpdateAfterWorkDataExists() {
        ContestTrackDO preset = track(614L, 1, "PRESET_TOPICS");
        when(trackMapper.selectById(614L)).thenReturn(preset);
        ContestTopicDO existingTopic = topic(714L);
        existingTopic.setTrackId(614L);
        when(topicMapper.selectById(714L)).thenReturn(existingTopic);
        when(workSubmissionMapper.countByEdition(EDITION_ID)).thenReturn(1L);
        ContestTopicUpdateRequest request = new ContestTopicUpdateRequest();
        request.setVersion(0);
        request.setTopicName("作品后改名");

        assertThatThrownBy(() ->
                service.updateTopic(714L, request, "key-work-topic-frozen")
        ).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode())
                        .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION.getCode()));
        verify(topicMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("第一个报名提交后禁止修改赛道内容模式")
    void rejectsContentModeChangeAfterRegistration() {
        ContestTrackDO preset = track(603L, 1, "PRESET_TOPICS");
        when(trackMapper.selectById(603L)).thenReturn(preset);
        when(teamMapper.selectFirstRegistrationIdForUpdate(EDITION_ID)).thenReturn(88L);
        ContestTrackUpdateRequest request = new ContestTrackUpdateRequest();
        request.setVersion(0);
        request.setTopicMode("SELF_PROPOSED");

        assertThatThrownBy(() -> service.updateTrack(603L, request, "key-frozen-mode"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode())
                                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION.getCode()));
        verify(trackMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("第一个报名提交后禁止新增固定赛题")
    void rejectsNewTopicAfterRegistration() {
        ContestTrackDO preset = track(604L, 1, "PRESET_TOPICS");
        when(trackMapper.selectById(604L)).thenReturn(preset);
        when(teamMapper.selectFirstRegistrationIdForUpdate(EDITION_ID)).thenReturn(88L);
        ContestTopicCreateRequest request = new ContestTopicCreateRequest();
        request.setTopicCode("T-FROZEN");
        request.setTopicName("报名后新增赛题");

        assertThatThrownBy(() -> service.createTopic(604L, request, "key-frozen-topic"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode())
                                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION.getCode()));
        verify(topicMapper, never()).insert(any(ContestTopicDO.class));
    }

    @Test
    @DisplayName("第一个报名提交后禁止停用固定赛题")
    void rejectsDisablingTopicAfterRegistration() {
        ContestTrackDO preset = track(605L, 1, "PRESET_TOPICS");
        ContestTopicDO topic = topic(705L);
        when(trackMapper.selectById(605L)).thenReturn(preset);
        when(topicMapper.selectById(705L)).thenReturn(topic);
        when(teamMapper.selectFirstRegistrationIdForUpdate(EDITION_ID)).thenReturn(88L);
        ContestTopicUpdateRequest request = new ContestTopicUpdateRequest();
        request.setVersion(0);
        request.setStatus(0);

        assertThatThrownBy(() -> service.updateTopic(705L, request, "key-frozen-disable"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode())
                                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION.getCode()));
        verify(topicMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("赛道名额可以提高，但不能低于当前占用数量")
    void validatesTrackQuotaAgainstOccupiedCount() {
        ContestTrackDO track = track(606L, 1, "NO_TOPIC");
        track.setMaxTeams(10);
        track.setOccupiedCount(5);
        when(trackMapper.selectById(606L)).thenReturn(track);

        ContestTrackUpdateRequest tooSmall = new ContestTrackUpdateRequest();
        tooSmall.setVersion(0);
        tooSmall.setMaxTeams(4);
        assertThatThrownBy(() -> service.updateTrack(606L, tooSmall, "key-quota-small"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));

        ContestTrackUpdateRequest increased = new ContestTrackUpdateRequest();
        increased.setVersion(0);
        increased.setMaxTeams(12);
        var result = service.updateTrack(606L, increased, "key-quota-increase");

        assertThat(result.version()).isEqualTo(1);
    }

    @Test
    @DisplayName("PATCH 显式 max_teams=null 可恢复不限量")
    void allowsExplicitNullMaxTeams() {
        ContestTrackDO track = track(607L, 1, "NO_TOPIC");
        track.setMaxTeams(10);
        track.setOccupiedCount(5);
        when(trackMapper.selectById(607L)).thenReturn(track);
        ContestTrackUpdateRequest request = new ContestTrackUpdateRequest();
        request.setVersion(0);
        request.setMaxTeams(null);

        var result = service.updateTrack(607L, request, "key-unlimited");

        assertThat(request.isMaxTeamsPresent()).isTrue();
        assertThat(result.version()).isEqualTo(1);
        verify(trackMapper).update(any(), any());
    }

    @Test
    @DisplayName("停用赛道的固定赛题不允许学生读取")
    void studentCannotReadTopicsFromDisabledTrack() {
        ContestTrackDO track = track(608L, 1, "PRESET_TOPICS");
        track.setStatus(0);
        when(trackMapper.selectById(608L)).thenReturn(track);
        when(accessMapper.selectEditionById(any())).thenReturn(edition());

        assertThatThrownBy(() -> service.listTopics(608L, false))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode()));
        verify(topicMapper, never()).selectEnabledByTrack(608L);
    }

    @Test
    @DisplayName("有可见赛道时学生不能读取隐藏默认赛道固定赛题")
    void studentCannotReadTopicsFromHiddenDefaultWhenVisibleTrackExists() {
        ContestTrackDO defaultTrack = track(609L, 0, "PRESET_TOPICS");
        defaultTrack.setIsDefault(1);
        when(trackMapper.selectById(609L)).thenReturn(defaultTrack);
        when(accessMapper.selectEditionById(any())).thenReturn(edition());
        when(trackMapper.selectVisibleByEdition(EDITION_ID))
                .thenReturn(List.of(track(610L, 1, "NO_TOPIC")));

        assertThatThrownBy(() -> service.listTopics(609L, false))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode()));
        verify(topicMapper, never()).selectEnabledByTrack(609L);
    }

    @Test
    @DisplayName("无可见赛道时学生可以读取有效隐藏默认赛道固定赛题")
    void studentCanReadTopicsFromEffectiveHiddenDefault() {
        ContestTrackDO defaultTrack = track(611L, 0, "PRESET_TOPICS");
        defaultTrack.setIsDefault(1);
        when(trackMapper.selectById(611L)).thenReturn(defaultTrack);
        when(accessMapper.selectEditionById(any())).thenReturn(edition());
        when(trackMapper.selectVisibleByEdition(EDITION_ID)).thenReturn(List.of());
        when(topicMapper.selectEnabledByTrack(611L)).thenReturn(List.of(topic(711L)));

        var result = service.listTopics(611L, false);

        assertThat(result).extracting(ContestTopicVO::id).containsExactly("711");
    }

    @Test
    @DisplayName("无可见赛道时普通隐藏赛道也不能由学生读取")
    void studentCannotReadTopicsFromHiddenAuthoredTrack() {
        ContestTrackDO hiddenTrack = track(612L, 0, "PRESET_TOPICS");
        when(trackMapper.selectById(612L)).thenReturn(hiddenTrack);
        when(accessMapper.selectEditionById(any())).thenReturn(edition());
        when(trackMapper.selectVisibleByEdition(EDITION_ID)).thenReturn(List.of());

        assertThatThrownBy(() -> service.listTopics(612L, false))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode()));
        verify(topicMapper, never()).selectEnabledByTrack(612L);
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

    private ContestTopicDO topic(Long id) {
        ContestTopicDO topic = new ContestTopicDO();
        topic.setId(id);
        topic.setTrackId(605L);
        topic.setTopicCode("T-001");
        topic.setTopicName("固定赛题");
        topic.setStatus(1);
        topic.setSortOrder(0);
        topic.setVersion(0);
        return topic;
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
