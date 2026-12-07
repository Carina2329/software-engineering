package com.campus.contest.module.work;

import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import com.campus.contest.module.contest.enums.EditionStatus;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.mapper.ContestTopicMapper;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.system.dto.AuthorizationSnapshot;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.module.team.entity.TeamDO;
import com.campus.contest.module.team.entity.TeamRegistrationDO;
import com.campus.contest.module.team.enums.TeamStatus;
import com.campus.contest.module.team.mapper.TeamMapper;
import com.campus.contest.module.team.mapper.TeamRegistrationMapper;
import com.campus.contest.module.team.service.TeamAuthorizationService;
import com.campus.contest.module.team.service.TeamReadScope;
import com.campus.contest.module.work.dto.WorkFileSetRequest;
import com.campus.contest.module.work.dto.WorkSubmissionCreateRequest;
import com.campus.contest.module.work.dto.WorkSubmissionPageQuery;
import com.campus.contest.module.work.entity.EditionWorkPolicyDO;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.entity.WorkFileDO;
import com.campus.contest.module.work.entity.WorkSubmissionDO;
import com.campus.contest.module.work.enums.WorkSubmissionStatus;
import com.campus.contest.module.work.mapper.EditionWorkPolicyMapper;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.UploadTaskMapper;
import com.campus.contest.module.work.mapper.WorkContentLockMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.module.work.service.WorkAuditService;
import com.campus.contest.module.work.service.impl.WorkFileContentValidator;
import com.campus.contest.module.work.service.impl.WorkSubmissionServiceImpl;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkSubmissionServiceImplTest {

    private static final Long USER_ID = 7L;
    private static final Long TEAM_ID = 10L;
    private static final Long REGISTRATION_ID = 20L;
    private static final Long EDITION_ID = 30L;
    private static final Long TRACK_ID = 40L;
    private static final Long SUBMISSION_ID = 50L;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Mock
    private WorkSubmissionMapper submissionMapper;
    @Mock
    private WorkFileMapper workFileMapper;
    @Mock
    private WorkContentLockMapper contentLockMapper;
    @Mock
    private EditionWorkPolicyMapper policyMapper;
    @Mock
    private TeamMapper teamMapper;
    @Mock
    private TeamRegistrationMapper registrationMapper;
    @Mock
    private ContestEditionMapper editionMapper;
    @Mock
    private ContestTrackMapper trackMapper;
    @Mock
    private ContestTopicMapper topicMapper;
    @Mock
    private FileMapper fileMapper;
    @Mock
    private UploadTaskMapper uploadTaskMapper;
    @Mock
    private TeamAuthorizationService teamAuthorizationService;
    @Mock
    private ContestAuthorizationService contestAuthorizationService;
    @Mock
    private AuthorizationSnapshotService authorizationSnapshotService;
    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private WorkFileContentValidator fileContentValidator;
    @Mock
    private WorkAuditService auditService;

    private WorkSubmissionServiceImpl service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(
                Instant.parse("2026-12-06T04:00:00Z"),
                ZONE
        );
        service = new WorkSubmissionServiceImpl(
                submissionMapper,
                workFileMapper,
                contentLockMapper,
                policyMapper,
                teamMapper,
                registrationMapper,
                editionMapper,
                trackMapper,
                topicMapper,
                fileMapper,
                uploadTaskMapper,
                teamAuthorizationService,
                contestAuthorizationService,
                authorizationSnapshotService,
                currentUserProvider,
                TestInfrastructure.passthroughIdempotencyService(),
                fileContentValidator,
                auditService,
                TestInfrastructure.transactionTemplate(),
                clock
        );
    }

    @Test
    void createBindsDraftToApprovedRegistrationAndIncrementsVersionNo() {
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(policyMapper.selectByEditionIdForUpdate(EDITION_ID)).thenReturn(policy());
        when(submissionMapper.selectByRegistrationAndStatusForUpdate(
                REGISTRATION_ID, WorkSubmissionStatus.DRAFT.databaseValue()
        )).thenReturn(null);
        when(submissionMapper.selectByRegistrationAndStatusForUpdate(
                REGISTRATION_ID, WorkSubmissionStatus.SUBMITTED.databaseValue()
        )).thenReturn(null);
        when(submissionMapper.selectMaxVersionNo(REGISTRATION_ID)).thenReturn(2);
        when(trackMapper.selectByIdForUpdate(TRACK_ID)).thenReturn(track());
        when(submissionMapper.insert(any(WorkSubmissionDO.class))).thenAnswer(invocation -> {
            WorkSubmissionDO entity = invocation.getArgument(0);
            entity.setId(SUBMISSION_ID);
            return 1;
        });
        WorkSubmissionCreateRequest request = new WorkSubmissionCreateRequest();
        request.setWorkTitle("作品标题");
        request.setSummary("作品说明");

        var response = service.create(TEAM_ID, request, "create-work");

        assertThat(response.id()).isEqualTo(String.valueOf(SUBMISSION_ID));
        assertThat(response.status()).isEqualTo("DRAFT");
        assertThat(response.versionNo()).isEqualTo(3);
        ArgumentCaptor<WorkSubmissionDO> captor =
                ArgumentCaptor.forClass(WorkSubmissionDO.class);
        verify(submissionMapper).insert(captor.capture());
        assertThat(captor.getValue().getRegistrationId()).isEqualTo(REGISTRATION_ID);
        assertThat(captor.getValue().getTrackIdSnapshot()).isEqualTo(TRACK_ID);
        assertThat(captor.getValue().getStatus())
                .isEqualTo(WorkSubmissionStatus.DRAFT.databaseValue());
    }

    @Test
    void submitRejectsWhenTeamHasSwitchedToAnotherRegistrationRound() {
        WorkSubmissionDO locked = submission();
        when(submissionMapper.selectById(SUBMISSION_ID)).thenReturn(locked);
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(submissionMapper.selectByIdForUpdate(SUBMISSION_ID)).thenReturn(locked);
        TeamDO team = team();
        team.setCurrentRegistrationId(21L);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team);
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);

        assertThatThrownBy(() ->
                service.submit(SUBMISSION_ID, locked.getVersion(), "submit-work")
        ).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(submissionMapper, never()).update(any(), any());
    }

    @Test
    void settingSameAttachmentAgainIsIdempotentAndDoesNotTouchWorkVersion() {
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        WorkSubmissionDO locked = submission();
        when(submissionMapper.selectById(SUBMISSION_ID)).thenReturn(locked);
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(submissionMapper.selectByIdForUpdate(SUBMISSION_ID)).thenReturn(locked);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(policyMapper.selectByEditionId(EDITION_ID)).thenReturn(policy());
        FileDO file = new FileDO();
        file.setId(9L);
        file.setUploaderId(USER_ID);
        file.setOriginalName("work.pdf");
        file.setFileSize(1024L);
        file.setDeleted(0);
        when(fileMapper.selectById(9L)).thenReturn(file);
        WorkFileDO existing = new WorkFileDO();
        existing.setId(3L);
        existing.setSubmissionId(SUBMISSION_ID);
        existing.setFileId(9L);
        existing.setFileType(1);
        when(workFileMapper.selectBySubmissionAndTypeForUpdate(SUBMISSION_ID, 1))
                .thenReturn(existing);
        WorkFileSetRequest request = new WorkFileSetRequest();
        request.setFileId("9");
        request.setVersion(locked.getVersion());

        var response = service.setFile(
                SUBMISSION_ID, "MAIN_DOCUMENT", request, "same-file"
        );

        assertThat(response.version()).isEqualTo(locked.getVersion());
        verify(workFileMapper, never()).insert(any(WorkFileDO.class));
        verify(workFileMapper, never()).update(any(), any());
        verify(submissionMapper, never()).touch(any(), any(), any(), any());
    }

    @Test
    void scopedSchoolAdminCanListSubmittedWorksWithinManagedEdition() {
        Long adminId = 8L;
        ContestEditionDO edition = edition();
        WorkSubmissionDO submitted = submission();
        submitted.setStatus(WorkSubmissionStatus.SUBMITTED.databaseValue());
        when(currentUserProvider.requireUserId()).thenReturn(adminId);
        when(teamAuthorizationService.requireEditionForList(EDITION_ID)).thenReturn(edition);
        when(authorizationSnapshotService.loadRequired(adminId)).thenReturn(
                new AuthorizationSnapshot(
                        adminId,
                        "school-admin",
                        1,
                        Set.of("SCHOOL_ADMIN"),
                        Set.of("submission:list", "submission:view"),
                        Set.of("ORGANIZATION")
                )
        );
        when(teamAuthorizationService.currentReadScope()).thenReturn(
                new TeamReadScope(
                        false,
                        adminId,
                        Set.of(100L),
                        Set.of(),
                        Set.of()
                )
        );
        when(submissionMapper.selectByEdition(EDITION_ID)).thenReturn(List.of(submitted));
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());

        var page = service.list(EDITION_ID, new WorkSubmissionPageQuery());

        assertThat(page.items()).singleElement().satisfies(item ->
                assertThat(item.status()).isEqualTo("SUBMITTED"));
        verify(contestAuthorizationService).requireContestEventManageable(edition);
    }

    @Test
    void teamFilterSkipsOtherTeamsBeforeLoadingTheirRows() {
        Long adminId = 8L;
        ContestEditionDO edition = edition();
        WorkSubmissionDO submitted = submission();
        submitted.setStatus(WorkSubmissionStatus.SUBMITTED.databaseValue());
        WorkSubmissionDO otherTeam = submission();
        otherTeam.setId(51L);
        otherTeam.setTeamId(11L);
        otherTeam.setStatus(WorkSubmissionStatus.SUBMITTED.databaseValue());

        when(currentUserProvider.requireUserId()).thenReturn(adminId);
        when(teamAuthorizationService.requireEditionForList(EDITION_ID)).thenReturn(edition);
        when(authorizationSnapshotService.loadRequired(adminId)).thenReturn(
                new AuthorizationSnapshot(
                        adminId,
                        "school-admin",
                        1,
                        Set.of("SCHOOL_ADMIN"),
                        Set.of("submission:list", "submission:view"),
                        Set.of("ORGANIZATION")
                )
        );
        when(teamAuthorizationService.currentReadScope()).thenReturn(
                new TeamReadScope(
                        false,
                        adminId,
                        Set.of(100L),
                        Set.of(),
                        Set.of()
                )
        );
        when(submissionMapper.selectByEdition(EDITION_ID))
                .thenReturn(List.of(submitted, otherTeam));
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        WorkSubmissionPageQuery query = new WorkSubmissionPageQuery();
        query.setTeamId(String.valueOf(TEAM_ID));

        var page = service.list(EDITION_ID, query);

        assertThat(page.items()).singleElement().satisfies(item ->
                assertThat(item.teamId()).isEqualTo(String.valueOf(TEAM_ID)));
        verify(teamMapper, never()).selectById(11L);
    }

    private TeamDO team() {
        TeamDO team = new TeamDO();
        team.setId(TEAM_ID);
        team.setEditionId(EDITION_ID);
        team.setLeaderId(USER_ID);
        team.setCurrentRegistrationId(REGISTRATION_ID);
        team.setStatus(TeamStatus.APPROVED.databaseValue());
        return team;
    }

    private TeamRegistrationDO registration() {
        TeamRegistrationDO registration = new TeamRegistrationDO();
        registration.setId(REGISTRATION_ID);
        registration.setTeamId(TEAM_ID);
        registration.setEditionId(EDITION_ID);
        registration.setStatus("APPROVED");
        registration.setTrackId(TRACK_ID);
        registration.setTrackNameSnapshot("默认赛道");
        return registration;
    }

    private ContestEditionDO edition() {
        ContestEditionDO edition = new ContestEditionDO();
        edition.setId(EDITION_ID);
        edition.setStatus(EditionStatus.REGISTERING.getDatabaseValue());
        edition.setWorkDeadline(LocalDateTime.of(2026, 12, 20, 23, 59));
        return edition;
    }

    private ContestTrackDO track() {
        ContestTrackDO track = new ContestTrackDO();
        track.setId(TRACK_ID);
        track.setEditionId(EDITION_ID);
        track.setTrackName("默认赛道");
        track.setTopicMode("NO_TOPIC");
        track.setStatus(1);
        track.setVisible(1);
        return track;
    }

    private EditionWorkPolicyDO policy() {
        return EditionWorkPolicyDO.defaults(
                EDITION_ID,
                USER_ID,
                LocalDateTime.of(2026, 12, 1, 9, 0)
        );
    }

    private WorkSubmissionDO submission() {
        WorkSubmissionDO submission = new WorkSubmissionDO();
        submission.setId(SUBMISSION_ID);
        submission.setTeamId(TEAM_ID);
        submission.setEditionId(EDITION_ID);
        submission.setRegistrationId(REGISTRATION_ID);
        submission.setVersionNo(1);
        submission.setStatus(WorkSubmissionStatus.DRAFT.databaseValue());
        submission.setTrackIdSnapshot(TRACK_ID);
        submission.setTrackNameSnapshot("默认赛道");
        submission.setTopicModeSnapshot("NO_TOPIC");
        submission.setWorkTitle("作品标题");
        submission.setVersion(4);
        submission.setDeleted(0);
        return submission;
    }
}
