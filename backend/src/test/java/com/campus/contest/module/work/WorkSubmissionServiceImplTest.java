package com.campus.contest.module.work;

import com.campus.contest.TestInfrastructure;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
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
import com.campus.contest.module.work.dto.WorkMaterialUrlUpdateRequest;
import com.campus.contest.module.work.dto.WorkSubmissionCreateRequest;
import com.campus.contest.module.work.dto.WorkSubmissionUpdateRequest;
import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import com.campus.contest.module.work.entity.EditionWorkMaterialDO;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.entity.WorkFileDO;
import com.campus.contest.module.work.entity.WorkSubmissionDO;
import com.campus.contest.module.work.entity.WorkSubmissionMaterialDO;
import com.campus.contest.module.work.enums.WorkSubmissionStatus;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.EditionWorkMaterialMapper;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.UploadTaskMapper;
import com.campus.contest.module.work.mapper.WorkContentLockMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMaterialMapper;
import com.campus.contest.module.work.service.WorkAuditService;
import com.campus.contest.module.work.service.impl.WorkFileContentValidator;
import com.campus.contest.module.work.service.impl.WorkSubmissionServiceImpl;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.apache.ibatis.builder.MapperBuilderAssistant;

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
import static org.mockito.Mockito.lenient;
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
    private static final Long CONFIG_ID = 60L;
    private static final Long FILE_MATERIAL_ID = 70L;
    private static final Long SNAPSHOT_ID = 80L;
    private static final Long FILE_ID = 90L;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Mock private WorkSubmissionMapper submissionMapper;
    @Mock private WorkFileMapper workFileMapper;
    @Mock private WorkContentLockMapper contentLockMapper;
    @Mock private EditionWorkConfigMapper configMapper;
    @Mock private EditionWorkMaterialMapper materialMapper;
    @Mock private WorkSubmissionMaterialMapper submissionMaterialMapper;
    @Mock private TeamMapper teamMapper;
    @Mock private TeamRegistrationMapper registrationMapper;
    @Mock private ContestEditionMapper editionMapper;
    @Mock private ContestTrackMapper trackMapper;
    @Mock private ContestTopicMapper topicMapper;
    @Mock private FileMapper fileMapper;
    @Mock private UploadTaskMapper uploadTaskMapper;
    @Mock private TeamAuthorizationService teamAuthorizationService;
    @Mock private ContestAuthorizationService contestAuthorizationService;
    @Mock private AuthorizationSnapshotService authorizationSnapshotService;
    @Mock private CurrentUserProvider currentUserProvider;
    @Mock private WorkFileContentValidator fileContentValidator;
    @Mock private WorkAuditService auditService;

    private WorkSubmissionServiceImpl service;

    @BeforeEach
    void setUp() {
        MapperBuilderAssistant assistant =
                new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, WorkSubmissionDO.class);
        TableInfoHelper.initTableInfo(assistant, EditionWorkConfigDO.class);
        TableInfoHelper.initTableInfo(assistant, EditionWorkMaterialDO.class);
        TableInfoHelper.initTableInfo(assistant, WorkSubmissionMaterialDO.class);
        Clock clock = Clock.fixed(
                Instant.parse("2026-12-10T04:00:00Z"),
                ZONE
        );
        service = new WorkSubmissionServiceImpl(
                submissionMapper,
                workFileMapper,
                contentLockMapper,
                configMapper,
                materialMapper,
                submissionMaterialMapper,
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
    void createFreezesMaterialVersionAndCreatesSnapshots() {
        stubDraftPrerequisites();
        when(configMapper.selectByEditionIdForUpdate(EDITION_ID))
                .thenReturn(config(null));
        when(materialMapper.selectActiveByConfigIdForUpdate(CONFIG_ID))
                .thenReturn(List.of(fileMaterial(), urlMaterial()));
        when(configMapper.update(any(), any())).thenReturn(1);
        when(submissionMapper.insert(any(WorkSubmissionDO.class)))
                .thenAnswer(invocation -> {
                    WorkSubmissionDO entity = invocation.getArgument(0);
                    entity.setId(SUBMISSION_ID);
                    return 1;
                });
        WorkSubmissionCreateRequest request = new WorkSubmissionCreateRequest();
        request.setWorkTitle("作品标题");

        var response = service.create(TEAM_ID, request, "create-work");

        assertThat(response.materialVersion()).isEqualTo(5);
        verify(submissionMaterialMapper, org.mockito.Mockito.times(2))
                .insert(any(WorkSubmissionMaterialDO.class));
    }

    @Test
    void submitChecksRequiredDynamicMaterialFromSnapshot() {
        WorkSubmissionDO draft = submission();
        when(submissionMapper.selectById(SUBMISSION_ID)).thenReturn(draft);
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(submissionMapper.selectByIdForUpdate(SUBMISSION_ID)).thenReturn(draft);
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(trackMapper.selectById(TRACK_ID)).thenReturn(track());
        WorkSubmissionMaterialDO required = snapshot("REQUIRED", "FILE");
        when(submissionMaterialMapper.selectBySubmissionId(SUBMISSION_ID))
                .thenReturn(List.of(required));
        when(materialMapper.selectById(FILE_MATERIAL_ID)).thenReturn(fileMaterial());
        WorkFileDO link = new WorkFileDO();
        link.setSubmissionMaterialId(SNAPSHOT_ID);
        link.setFileId(FILE_ID);
        when(workFileMapper.selectBySubmissionMaterialId(SNAPSHOT_ID))
                .thenReturn(List.of(link));
        FileDO file = file();
        when(fileMapper.selectById(FILE_ID)).thenReturn(file);
        when(submissionMapper.update(any(), any())).thenReturn(1);

        var response = service.submit(SUBMISSION_ID, draft.getVersion(), "submit-work");

        assertThat(response.status()).isEqualTo("SUBMITTED");
    }

    @Test
    void submitRejectsMissingRequiredDynamicMaterial() {
        WorkSubmissionDO draft = submission();
        when(submissionMapper.selectById(SUBMISSION_ID)).thenReturn(draft);
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(submissionMapper.selectByIdForUpdate(SUBMISSION_ID)).thenReturn(draft);
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(trackMapper.selectById(TRACK_ID)).thenReturn(track());
        when(submissionMaterialMapper.selectBySubmissionId(SUBMISSION_ID))
                .thenReturn(List.of(snapshot("REQUIRED", "FILE")));
        when(materialMapper.selectById(FILE_MATERIAL_ID)).thenReturn(fileMaterial());
        when(workFileMapper.selectBySubmissionMaterialId(SNAPSHOT_ID))
                .thenReturn(List.of());

        assertThatThrownBy(() ->
                service.submit(SUBMISSION_ID, draft.getVersion(), "missing-file")
        ).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        verify(submissionMapper, never()).update(any(), any());
    }

    @Test
    void setFilesReplacesMaterialFileCollectionAndRejectsDuplicates() {
        stubFileWritePrerequisites();
        when(workFileMapper.selectBySubmissionMaterialIdForUpdate(SNAPSHOT_ID))
                .thenReturn(List.of());
        FileDO file = file();
        when(fileMapper.selectById(FILE_ID)).thenReturn(file);
        when(workFileMapper.countBySubmission(SUBMISSION_ID)).thenReturn(0L);
        when(workFileMapper.sumFileSizeBySubmission(SUBMISSION_ID)).thenReturn(0L);
        when(submissionMapper.touch(any(), any(), any(), any())).thenReturn(1);
        WorkFileSetRequest request = new WorkFileSetRequest();
        request.setFileIds(List.of(String.valueOf(FILE_ID)));
        request.setVersion(0);

        var response = service.setFiles(
                SUBMISSION_ID, SNAPSHOT_ID, request, "set-files"
        );

        assertThat(response.fileIds()).containsExactly(String.valueOf(FILE_ID));
        verify(workFileMapper).insert(any(WorkFileDO.class));

        WorkFileSetRequest duplicate = new WorkFileSetRequest();
        duplicate.setFileIds(List.of("90", "90"));
        duplicate.setVersion(0);
        assertThatThrownBy(() ->
                service.setFiles(SUBMISSION_ID, SNAPSHOT_ID, duplicate, "duplicate")
        ).isInstanceOf(BizException.class);
    }

    @Test
    void deadlineEqualityClosesAllStudentWrites() {
        WorkSubmissionDO draft = submission();
        when(submissionMapper.selectById(SUBMISSION_ID)).thenReturn(draft);
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(submissionMapper.selectByIdForUpdate(SUBMISSION_ID)).thenReturn(draft);
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        ContestEditionDO edition = edition();
        edition.setWorkDeadline(LocalDateTime.of(2026, 12, 10, 12, 0));
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);

        assertThatThrownBy(() ->
                service.submit(SUBMISSION_ID, 0, "deadline")
        ).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode()).isEqualTo(
                        ErrorCode.BUSINESS_DEADLINE_PASSED.getCode()
                ));
    }

    @Test
    void updateWritesUrlToMaterialSnapshot() {
        WorkSubmissionDO draft = submission();
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(submissionMapper.selectById(SUBMISSION_ID)).thenReturn(draft);
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(submissionMapper.selectByIdForUpdate(SUBMISSION_ID)).thenReturn(draft);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(trackMapper.selectById(TRACK_ID)).thenReturn(track());
        WorkSubmissionMaterialDO url = snapshot("OPTIONAL", "URL");
        when(submissionMaterialMapper.selectBySubmissionIdForUpdate(SUBMISSION_ID))
                .thenReturn(List.of(url));
        EditionWorkMaterialDO definition = urlMaterial();
        definition.setId(FILE_MATERIAL_ID);
        when(materialMapper.selectById(FILE_MATERIAL_ID)).thenReturn(definition);
        when(submissionMapper.update(any(), any())).thenReturn(1);
        when(submissionMaterialMapper.update(any(), any())).thenReturn(1);
        WorkMaterialUrlUpdateRequest materialUrl = new WorkMaterialUrlUpdateRequest();
        materialUrl.setSubmissionMaterialId(String.valueOf(SNAPSHOT_ID));
        materialUrl.setUrlValue("https://video.example/demo");
        WorkSubmissionUpdateRequest request = new WorkSubmissionUpdateRequest();
        request.setVersion(0);
        request.setWorkTitle("作品标题");
        request.setMaterialUrls(List.of(materialUrl));

        var response = service.update(SUBMISSION_ID, request, "update-url");

        assertThat(response.version()).isEqualTo(1);
        verify(submissionMaterialMapper).update(any(), any());
    }

    @Test
    void rejectsFileSchemeUrl() {
        assertInvalidUrlRejected("file:///etc/passwd");
    }

    @Test
    void rejectsJavaScriptUrl() {
        assertInvalidUrlRejected("javascript:alert(1)");
    }

    @Test
    void rejectsHttpUrlWithoutHost() {
        assertInvalidUrlRejected("http://");
    }

    @Test
    void rejectsMalformedUri() {
        assertInvalidUrlRejected("http://[::1");
    }

    private void assertInvalidUrlRejected(String invalidUrl) {
        WorkSubmissionDO draft = submission();
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(submissionMapper.selectById(SUBMISSION_ID)).thenReturn(draft);
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(submissionMapper.selectByIdForUpdate(SUBMISSION_ID)).thenReturn(draft);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(trackMapper.selectById(TRACK_ID)).thenReturn(track());
        WorkSubmissionMaterialDO url = snapshot("OPTIONAL", "URL");
        when(submissionMaterialMapper.selectBySubmissionIdForUpdate(SUBMISSION_ID))
                .thenReturn(List.of(url));
        EditionWorkMaterialDO definition = urlMaterial();
        definition.setId(FILE_MATERIAL_ID);
        when(materialMapper.selectById(FILE_MATERIAL_ID)).thenReturn(definition);
        when(submissionMapper.update(any(), any())).thenReturn(1);
        WorkMaterialUrlUpdateRequest materialUrl = new WorkMaterialUrlUpdateRequest();
        materialUrl.setSubmissionMaterialId(String.valueOf(SNAPSHOT_ID));
        materialUrl.setUrlValue(invalidUrl);
        WorkSubmissionUpdateRequest request = new WorkSubmissionUpdateRequest();
        request.setVersion(0);
        request.setWorkTitle("作品标题");
        request.setMaterialUrls(List.of(materialUrl));

        assertThatThrownBy(() -> service.update(SUBMISSION_ID, request, "update-url"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(
                                ErrorCode.INVALID_PARAM.getCode()
                        ));
    }

    @Test
    void disabledMaterialRejectsFileWrite() {
        when(submissionMapper.selectById(SUBMISSION_ID)).thenReturn(submission());
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(submissionMapper.selectByIdForUpdate(SUBMISSION_ID))
                .thenReturn(submission());
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(submissionMaterialMapper.selectBySubmissionAndIdForUpdate(
                SUBMISSION_ID, SNAPSHOT_ID
        )).thenReturn(snapshot("DISABLED", "FILE"));
        WorkFileSetRequest request = new WorkFileSetRequest();
        request.setFileIds(List.of(String.valueOf(FILE_ID)));
        request.setVersion(0);

        assertThatThrownBy(() ->
                service.setFiles(SUBMISSION_ID, SNAPSHOT_ID, request, "disabled")
        ).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode()).isEqualTo(
                        ErrorCode.BUSINESS_CONFLICT.getCode()
                ));
        verify(workFileMapper, never()).insert(any(WorkFileDO.class));
    }

    @Test
    void reorderedFileCollectionUpdatesSortAndVersion() {
        stubFileWritePrerequisites();
        WorkFileDO first = new WorkFileDO();
        first.setId(1L);
        first.setSubmissionMaterialId(SNAPSHOT_ID);
        first.setFileId(FILE_ID);
        first.setSortNo(1);
        WorkFileDO second = new WorkFileDO();
        second.setId(2L);
        second.setSubmissionMaterialId(SNAPSHOT_ID);
        second.setFileId(FILE_ID + 1);
        second.setSortNo(2);
        when(workFileMapper.selectBySubmissionMaterialIdForUpdate(SNAPSHOT_ID))
                .thenReturn(List.of(first, second));
        FileDO firstFile = file();
        FileDO secondFile = file();
        secondFile.setId(FILE_ID + 1);
        when(fileMapper.selectById(FILE_ID)).thenReturn(firstFile);
        when(fileMapper.selectById(FILE_ID + 1)).thenReturn(secondFile);
        when(workFileMapper.countOtherTeamReferences(FILE_ID, TEAM_ID)).thenReturn(0L);
        when(workFileMapper.countOtherTeamReferences(FILE_ID + 1, TEAM_ID))
                .thenReturn(0L);
        when(workFileMapper.countBySubmission(SUBMISSION_ID)).thenReturn(2L);
        when(workFileMapper.sumFileSizeBySubmission(SUBMISSION_ID)).thenReturn(2048L);
        when(submissionMapper.touch(any(), any(), any(), any())).thenReturn(1);
        WorkFileSetRequest request = new WorkFileSetRequest();
        request.setFileIds(List.of(
                String.valueOf(FILE_ID + 1),
                String.valueOf(FILE_ID)
        ));
        request.setVersion(0);

        var response = service.setFiles(
                SUBMISSION_ID, SNAPSHOT_ID, request, "reorder"
        );

        assertThat(response.fileIds()).containsExactly(
                String.valueOf(FILE_ID + 1),
                String.valueOf(FILE_ID)
        );
        assertThat(response.version()).isEqualTo(1);
        ArgumentCaptor<WorkFileDO> captor = ArgumentCaptor.forClass(WorkFileDO.class);
        verify(workFileMapper, org.mockito.Mockito.times(2)).insert(captor.capture());
        assertThat(captor.getAllValues()).extracting(WorkFileDO::getSortNo)
                .containsExactly(1, 2);
        assertThat(captor.getAllValues()).extracting(WorkFileDO::getFileId)
                .containsExactly(FILE_ID + 1, FILE_ID);
    }

    @Test
    void teacherDetailOnlyReturnsBlindReviewMaterials() {
        WorkSubmissionDO submitted = submission();
        submitted.setStatus(WorkSubmissionStatus.SUBMITTED.databaseValue());
        TeamDO team = team();
        team.setTeacherId(8L);
        AuthorizationSnapshot teacher = new AuthorizationSnapshot(
                8L, "teacher", 1, Set.of("TEACHER"),
                Set.of("submission:view"), Set.of("GUIDED")
        );
        stubDetailAccess(
                submitted, team, 8L, teacher,
                new TeamReadScope(false, 8L, Set.of(), Set.of(), Set.of())
        );
        stubMixedMaterials();

        var response = service.detail(SUBMISSION_ID);

        assertThat(response.materials())
                .extracting(material -> material.materialName())
                .containsExactly("主文件");
        assertThat(response.materials().get(0).files())
                .extracting(file -> file.fileName())
                .containsExactly("work.pdf");
        verify(fileMapper, never()).selectById(FILE_ID + 1);
    }

    @Test
    void leaderDetailKeepsAdminOnlyMaterials() {
        WorkSubmissionDO submitted = submission();
        submitted.setStatus(WorkSubmissionStatus.SUBMITTED.databaseValue());
        TeamDO team = team();
        AuthorizationSnapshot leader = new AuthorizationSnapshot(
                USER_ID, "leader", 1, Set.of("STUDENT"),
                Set.of("submission:view"), Set.of("SELF")
        );
        stubDetailAccess(
                submitted, team, USER_ID, leader,
                new TeamReadScope(false, USER_ID, Set.of(), Set.of(), Set.of())
        );
        stubMixedMaterials();

        var response = service.detail(SUBMISSION_ID);

        assertThat(response.materials())
                .extracting(material -> material.materialName())
                .containsExactly("主文件", "身份材料");
        assertThat(response.materials().get(1).files())
                .extracting(file -> file.fileName())
                .containsExactly("secret-admin.pdf");
    }

    @Test
    void administratorDetailKeepsAdminOnlyMaterials() {
        WorkSubmissionDO submitted = submission();
        submitted.setStatus(WorkSubmissionStatus.SUBMITTED.databaseValue());
        TeamDO team = team();
        AuthorizationSnapshot administrator = new AuthorizationSnapshot(
                1L, "admin", 1, Set.of("ADMIN"),
                Set.of("submission:view"), Set.of("ALL")
        );
        stubDetailAccess(
                submitted, team, 1L, administrator,
                new TeamReadScope(true, 1L, Set.of(), Set.of(), Set.of())
        );
        stubMixedMaterials();

        var response = service.detail(SUBMISSION_ID);

        assertThat(response.materials())
                .extracting(material -> material.materialName())
                .containsExactly("主文件", "身份材料");
        assertThat(response.materials().get(1).files())
                .extracting(file -> file.fileName())
                .containsExactly("secret-admin.pdf");
    }

    private void stubDetailAccess(
            WorkSubmissionDO submission,
            TeamDO team,
            Long userId,
            AuthorizationSnapshot snapshot,
            TeamReadScope scope
    ) {
        when(submissionMapper.selectById(SUBMISSION_ID)).thenReturn(submission);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(currentUserProvider.requireUserId()).thenReturn(userId);
        when(authorizationSnapshotService.loadRequired(userId)).thenReturn(snapshot);
        when(teamAuthorizationService.currentReadScope()).thenReturn(scope);
    }

    private void stubMixedMaterials() {
        WorkSubmissionMaterialDO blind = snapshot("REQUIRED", "FILE");
        WorkSubmissionMaterialDO adminOnly = snapshot("REQUIRED", "FILE");
        adminOnly.setId(SNAPSHOT_ID + 1);
        adminOnly.setEditionMaterialId(FILE_MATERIAL_ID + 1);
        adminOnly.setMaterialNameSnapshot("身份材料");
        adminOnly.setVisibilitySnapshot("ADMIN_ONLY");
        WorkFileDO blindLink = new WorkFileDO();
        blindLink.setSubmissionMaterialId(SNAPSHOT_ID);
        blindLink.setFileId(FILE_ID);
        WorkFileDO adminLink = new WorkFileDO();
        adminLink.setSubmissionMaterialId(SNAPSHOT_ID + 1);
        adminLink.setFileId(FILE_ID + 1);
        FileDO adminFile = file();
        adminFile.setId(FILE_ID + 1);
        adminFile.setOriginalName("secret-admin.pdf");
        lenient().when(submissionMaterialMapper.selectBySubmissionId(SUBMISSION_ID))
                .thenReturn(List.of(blind, adminOnly));
        lenient().when(workFileMapper.selectBySubmissionMaterialId(SNAPSHOT_ID))
                .thenReturn(List.of(blindLink));
        lenient().when(workFileMapper.selectBySubmissionMaterialId(SNAPSHOT_ID + 1))
                .thenReturn(List.of(adminLink));
        lenient().when(fileMapper.selectById(FILE_ID)).thenReturn(file());
        lenient().when(fileMapper.selectById(FILE_ID + 1)).thenReturn(adminFile);
    }

    private void stubDraftPrerequisites() {
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(submissionMapper.selectByRegistrationAndStatusForUpdate(
                REGISTRATION_ID, WorkSubmissionStatus.DRAFT.databaseValue()
        )).thenReturn(null);
        when(submissionMapper.selectByRegistrationAndStatusForUpdate(
                REGISTRATION_ID, WorkSubmissionStatus.SUBMITTED.databaseValue()
        )).thenReturn(null);
        when(submissionMapper.selectMaxVersionNo(REGISTRATION_ID)).thenReturn(0);
        when(trackMapper.selectByIdForUpdate(TRACK_ID)).thenReturn(track());
    }

    private void stubFileWritePrerequisites() {
        when(submissionMapper.selectById(SUBMISSION_ID)).thenReturn(submission());
        when(registrationMapper.selectActiveByIdForUpdate(REGISTRATION_ID))
                .thenReturn(registration());
        when(submissionMapper.selectByIdForUpdate(SUBMISSION_ID)).thenReturn(submission());
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(submissionMaterialMapper.selectBySubmissionAndIdForUpdate(
                SUBMISSION_ID, SNAPSHOT_ID
        )).thenReturn(snapshot("REQUIRED", "FILE"));
        when(materialMapper.selectById(FILE_MATERIAL_ID)).thenReturn(fileMaterial());
        when(uploadTaskMapper.selectCount(any())).thenReturn(0L);
        when(workFileMapper.countOtherTeamReferences(FILE_ID, TEAM_ID)).thenReturn(0L);
    }

    private WorkSubmissionDO submission() {
        WorkSubmissionDO submission = new WorkSubmissionDO();
        submission.setId(SUBMISSION_ID);
        submission.setTeamId(TEAM_ID);
        submission.setEditionId(EDITION_ID);
        submission.setRegistrationId(REGISTRATION_ID);
        submission.setVersionNo(1);
        submission.setStatus(WorkSubmissionStatus.DRAFT.databaseValue());
        submission.setWorkTitle("作品标题");
        submission.setTrackIdSnapshot(TRACK_ID);
        submission.setTrackNameSnapshot("默认赛道");
        submission.setTopicModeSnapshot("NO_TOPIC");
        submission.setVersion(0);
        return submission;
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

    private EditionWorkConfigDO config(LocalDateTime frozenAt) {
        EditionWorkConfigDO config = new EditionWorkConfigDO();
        config.setId(CONFIG_ID);
        config.setEditionId(EDITION_ID);
        config.setMaterialVersion(5);
        config.setMaterialFrozenAt(frozenAt);
        config.setRubricVersion(0);
        return config;
    }

    private EditionWorkMaterialDO fileMaterial() {
        EditionWorkMaterialDO material = new EditionWorkMaterialDO();
        material.setId(FILE_MATERIAL_ID);
        material.setConfigId(CONFIG_ID);
        material.setMaterialName("主文件");
        material.setMaterialType("FILE");
        material.setMaterialMode("REQUIRED");
        material.setVisibility("BLIND_REVIEW");
        material.setSortNo(1);
        material.setAllowedExtensions("pdf");
        material.setMaxFileSizeBytes(10L * 1024L * 1024L);
        material.setDeleted(0);
        material.setVersion(0);
        return material;
    }

    private EditionWorkMaterialDO urlMaterial() {
        EditionWorkMaterialDO material = new EditionWorkMaterialDO();
        material.setId(71L);
        material.setConfigId(CONFIG_ID);
        material.setMaterialName("演示视频");
        material.setMaterialType("URL");
        material.setMaterialMode("OPTIONAL");
        material.setVisibility("BLIND_REVIEW");
        material.setSortNo(2);
        material.setMaxLength(1000);
        material.setDeleted(0);
        material.setVersion(0);
        return material;
    }

    private WorkSubmissionMaterialDO snapshot(String mode, String type) {
        WorkSubmissionMaterialDO snapshot = new WorkSubmissionMaterialDO();
        snapshot.setId(SNAPSHOT_ID);
        snapshot.setSubmissionId(SUBMISSION_ID);
        snapshot.setEditionMaterialId(FILE_MATERIAL_ID);
        snapshot.setMaterialNameSnapshot("主文件");
        snapshot.setMaterialTypeSnapshot(type);
        snapshot.setMaterialModeSnapshot(mode);
        snapshot.setVisibilitySnapshot("BLIND_REVIEW");
        snapshot.setSortNoSnapshot(1);
        snapshot.setDeleted(0);
        snapshot.setVersion(0);
        return snapshot;
    }

    private FileDO file() {
        FileDO file = new FileDO();
        file.setId(FILE_ID);
        file.setUploaderId(USER_ID);
        file.setOriginalName("work.pdf");
        file.setFileSize(1024L);
        file.setDeleted(0);
        return file;
    }
}