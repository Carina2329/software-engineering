package com.campus.contest.module.work;

import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import com.campus.contest.module.work.entity.EditionWorkMaterialDO;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.EditionWorkMaterialMapper;
import com.campus.contest.module.work.service.WorkMaterialProvisioner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkMaterialProvisionerTest {

    private static final Long EDITION_ID = 30L;
    private static final Long CONFIG_ID = 40L;
    private static final Long OPERATOR_ID = 7L;

    @Mock
    private EditionWorkConfigMapper configMapper;
    @Mock
    private EditionWorkMaterialMapper materialMapper;

    private WorkMaterialProvisioner provisioner;

    @BeforeEach
    void setUp() {
        provisioner = new WorkMaterialProvisioner(configMapper, materialMapper);
    }

    @Test
    void concurrentConfigInsertReusesWinnerAndFillsMissingDefaults() {
        EditionWorkConfigDO winner = new EditionWorkConfigDO();
        winner.setId(CONFIG_ID);
        winner.setEditionId(EDITION_ID);
        winner.setMaterialVersion(8);
        when(configMapper.selectByEditionId(EDITION_ID))
                .thenReturn(null, winner);
        when(configMapper.insert(any(EditionWorkConfigDO.class)))
                .thenThrow(new DuplicateKeyException("uk_edition_work_config_edition"));
        EditionWorkMaterialDO existing = new EditionWorkMaterialDO();
        existing.setMaterialName("作品主文件");
        when(materialMapper.selectActiveByConfigId(CONFIG_ID))
                .thenReturn(List.of(existing));

        provisioner.ensureDefaults(EDITION_ID, OPERATOR_ID, LocalDateTime.now());

        verify(materialMapper, times(3)).insert(any(EditionWorkMaterialDO.class));
        assertThat(winner.getMaterialVersion()).isEqualTo(8);
    }

    @Test
    void hasConfigOnlyChecksDynamicConfig() {
        when(configMapper.selectByEditionId(EDITION_ID))
                .thenReturn(new EditionWorkConfigDO());

        assertThat(provisioner.hasConfig(EDITION_ID)).isTrue();
    }
}
