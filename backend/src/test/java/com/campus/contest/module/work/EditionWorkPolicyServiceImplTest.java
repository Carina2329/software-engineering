package com.campus.contest.module.work;

import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.work.dto.EditionWorkPolicyUpdateRequest;
import com.campus.contest.module.work.entity.EditionWorkPolicyDO;
import com.campus.contest.module.work.mapper.EditionWorkPolicyMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.module.work.service.WorkAuditService;
import com.campus.contest.module.work.service.impl.EditionWorkPolicyServiceImpl;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EditionWorkPolicyServiceImplTest {

    private static final Long EDITION_ID = 30L;
    private static final Long OPERATOR_ID = 7L;

    @Mock
    private EditionWorkPolicyMapper policyMapper;
    @Mock
    private WorkSubmissionMapper submissionMapper;
    @Mock
    private ContestEditionMapper editionMapper;
    @Mock
    private ContestAccessMapper accessMapper;
    @Mock
    private ContestAuthorizationService authorizationService;
    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private WorkAuditService auditService;

    private EditionWorkPolicyServiceImpl service;

    @BeforeEach
    void setUp() {
        IdempotencyService idempotencyService =
                TestInfrastructure.passthroughIdempotencyService();
        service = new EditionWorkPolicyServiceImpl(
                policyMapper,
                submissionMapper,
                editionMapper,
                accessMapper,
                authorizationService,
                currentUserProvider,
                idempotencyService,
                auditService,
                TestInfrastructure.transactionTemplate()
        );
    }

    @Test
    void studentPolicyDoesNotExposeDisabledMaterials() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        when(authorizationService.currentAccessCriteria()).thenReturn(criteria);
        when(accessMapper.selectEditionById(any())).thenReturn(edition());
        EditionWorkPolicyDO policy = EditionWorkPolicyDO.defaults(
                EDITION_ID, OPERATOR_ID, LocalDateTime.now()
        );
        policy.setMainMaterialMode("DISABLED");
        policy.setMainMaterialName(null);
        policy.setMainMaterialExtensions(null);
        policy.setMainMaterialMaxMb(null);
        when(policyMapper.selectByEditionId(EDITION_ID)).thenReturn(policy);
        when(submissionMapper.countByEdition(EDITION_ID)).thenReturn(0L);

        var response = service.getStudentPolicy(EDITION_ID);

        assertThat(response.mainMaterialMode()).isNull();
        assertThat(response.mainMaterialName()).isNull();
        assertThat(response.codeArchiveMode()).isEqualTo("OPTIONAL");
        assertThat(response.configFrozen()).isFalse();
    }

    @Test
    void policyUpdateIsFrozenAfterAnyWorkDataExists() {
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(currentUserProvider.requireUserId()).thenReturn(OPERATOR_ID);
        EditionWorkPolicyDO policy = EditionWorkPolicyDO.defaults(
                EDITION_ID, OPERATOR_ID, LocalDateTime.now()
        );
        when(policyMapper.selectByEditionIdForUpdate(EDITION_ID)).thenReturn(policy);
        when(submissionMapper.countByEdition(EDITION_ID)).thenReturn(1L);

        assertThatThrownBy(() ->
                service.update(EDITION_ID, validUpdate(), "policy-frozen")
        ).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(policyMapper, never()).update(any(), any());
    }

    private EditionWorkPolicyUpdateRequest validUpdate() {
        EditionWorkPolicyUpdateRequest request = new EditionWorkPolicyUpdateRequest();
        request.setVersion(0);
        request.setMainMaterialMode("OPTIONAL");
        request.setMainMaterialName("作品主文件");
        request.setMainMaterialExtensions("pdf");
        request.setMainMaterialMaxMb(50);
        request.setCodeArchiveMode("OPTIONAL");
        request.setCodeArchiveExtensions("zip");
        request.setCodeArchiveMaxMb(500);
        request.setDemoVideoMode("OPTIONAL");
        request.setDemoVideoMaxLength(1000);
        request.setGitRepoMode("OPTIONAL");
        request.setGitRepoMaxLength(500);
        return request;
    }

    private ContestEditionDO edition() {
        ContestEditionDO edition = new ContestEditionDO();
        edition.setId(EDITION_ID);
        edition.setOwnerOrgId(10L);
        edition.setSchoolId(10L);
        edition.setLevel("SCHOOL");
        edition.setStatus(1);
        return edition;
    }
}
