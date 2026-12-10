package com.campus.contest.module.work;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.work.dto.EditionWorkPolicyUpdateRequest;
import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import com.campus.contest.module.work.entity.EditionWorkMaterialDO;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.EditionWorkMaterialMapper;
import com.campus.contest.module.work.service.WorkAuditService;
import com.campus.contest.module.work.service.impl.EditionWorkPolicyServiceImpl;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.apache.ibatis.builder.MapperBuilderAssistant;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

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
    private static final Long CONFIG_ID = 40L;

    @Mock
    private EditionWorkConfigMapper configMapper;
    @Mock
    private EditionWorkMaterialMapper materialMapper;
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
        MapperBuilderAssistant assistant =
                new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, EditionWorkConfigDO.class);
        TableInfoHelper.initTableInfo(assistant, EditionWorkMaterialDO.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-10T04:00:00Z"),
                ZoneId.of("Asia/Shanghai"));
        service = new EditionWorkPolicyServiceImpl(
                configMapper,
                materialMapper,
                editionMapper,
                accessMapper,
                authorizationService,
                currentUserProvider,
                TestInfrastructure.passthroughIdempotencyService(),
                auditService,
                TestInfrastructure.transactionTemplate(),
                clock
        );
    }

    @Test
    void studentPolicyReturnsOnlyEnabledDynamicMaterials() {
        when(authorizationService.currentAccessCriteria())
                .thenReturn(new ContestAccessCriteria());
        when(accessMapper.selectEditionById(any())).thenReturn(edition());
        when(configMapper.selectByEditionId(EDITION_ID)).thenReturn(config(null));
        when(materialMapper.selectActiveByConfigId(CONFIG_ID)).thenReturn(List.of(
                material(1L, "主文件", "FILE", "OPTIONAL", 1),
                material(2L, "关闭材料", "URL", "DISABLED", 2),
                material(3L, "演示视频", "URL", "REQUIRED", 3)
        ));

        var response = service.getStudentPolicy(EDITION_ID);

        assertThat(response.materialVersion()).isEqualTo(3);
        assertThat(response.materials()).extracting(item -> item.materialName())
                .containsExactly("主文件", "演示视频");
    }

    @Test
    void policyUpdateIsFrozenAfterFirstDraftSnapshot() {
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(currentUserProvider.requireUserId()).thenReturn(OPERATOR_ID);
        when(configMapper.selectByEditionIdForUpdate(EDITION_ID))
                .thenReturn(config(LocalDateTime.now()));

        assertThatThrownBy(() ->
                service.update(EDITION_ID, validUpdate(), "policy-frozen")
        ).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode()).isEqualTo(
                        ErrorCode.BUSINESS_CONFLICT.getCode()
                ));
        verify(materialMapper, never()).insert(any(EditionWorkMaterialDO.class));
        verify(configMapper, never()).update(any(), any());
    }

    @Test
    void policyUpdateReplacesDynamicMaterialsAndIncrementsVersion() {
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        when(currentUserProvider.requireUserId()).thenReturn(OPERATOR_ID);
        EditionWorkConfigDO locked = config(null);
        when(configMapper.selectByEditionIdForUpdate(EDITION_ID)).thenReturn(locked);
        EditionWorkMaterialDO existing = material(
                1L, "主文件", "FILE", "OPTIONAL", 1
        );
        when(materialMapper.selectActiveByConfigIdForUpdate(CONFIG_ID))
                .thenReturn(List.of(existing));
        when(materialMapper.update(any(), any())).thenReturn(1);
        when(configMapper.update(any(), any())).thenReturn(1);
        EditionWorkConfigDO updated = config(null);
        updated.setMaterialVersion(4);
        when(configMapper.selectByEditionId(EDITION_ID)).thenReturn(updated);
        EditionWorkMaterialDO refreshed = material(
                1L, "主文件", "FILE", "REQUIRED", 1
        );
        refreshed.setVersion(1);
        when(materialMapper.selectActiveByConfigId(CONFIG_ID))
                .thenReturn(List.of(refreshed));

        var response = service.update(EDITION_ID, validUpdate(), "policy-update");

        assertThat(response.materialVersion()).isEqualTo(4);
        assertThat(response.materials()).singleElement().satisfies(item ->
                assertThat(item.materialMode()).isEqualTo("REQUIRED"));
    }

    @Test
    void policyUpdateRejectsUnknownFileExtension() {
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition());
        EditionWorkPolicyUpdateRequest request = validUpdate();
        request.getMaterials().get(0).setAllowedExtensions("exe");

        assertThatThrownBy(() ->
                service.update(EDITION_ID, request, "unsupported-extension")
        ).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    private EditionWorkConfigDO config(LocalDateTime frozenAt) {
        EditionWorkConfigDO config = new EditionWorkConfigDO();
        config.setId(CONFIG_ID);
        config.setEditionId(EDITION_ID);
        config.setMaterialVersion(3);
        config.setMaterialFrozenAt(frozenAt);
        config.setRubricVersion(0);
        return config;
    }

    private EditionWorkMaterialDO material(
            Long id,
            String name,
            String type,
            String mode,
            int sortNo
    ) {
        EditionWorkMaterialDO material = new EditionWorkMaterialDO();
        material.setId(id);
        material.setConfigId(CONFIG_ID);
        material.setMaterialName(name);
        material.setMaterialType(type);
        material.setMaterialMode(mode);
        material.setVisibility("BLIND_REVIEW");
        material.setSortNo(sortNo);
        material.setVersion(0);
        if ("FILE".equals(type)) {
            material.setAllowedExtensions("pdf");
            material.setMaxFileSizeBytes(1024L);
        } else {
            material.setMaxLength(1000);
        }
        return material;
    }

    private EditionWorkPolicyUpdateRequest validUpdate() {
        EditionWorkPolicyUpdateRequest request =
                new EditionWorkPolicyUpdateRequest();
        request.setMaterialVersion(3);
        EditionWorkPolicyUpdateRequest.MaterialRequest material =
                new EditionWorkPolicyUpdateRequest.MaterialRequest();
        material.setMaterialName("主文件");
        material.setMaterialType("FILE");
        material.setMaterialMode("OPTIONAL");
        material.setVisibility("BLIND_REVIEW");
        material.setSortNo(1);
        material.setAllowedExtensions("pdf");
        material.setMaxFileSizeBytes(1024L);
        request.setMaterials(List.of(material));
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
