package com.campus.contest.module.work.service;

import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import com.campus.contest.module.work.entity.EditionWorkMaterialDO;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.EditionWorkMaterialMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 幂等创建届次默认动态材料配置。
 *
 * 创建届次和补偿历史届次都可能并发调用；唯一键冲突后重新读取现有行，
 * 只补齐缺失材料，不覆盖管理员已经修改过的配置或 version。
 */
@Service
@RequiredArgsConstructor
public class WorkMaterialProvisioner {

    private final EditionWorkConfigMapper configMapper;
    private final EditionWorkMaterialMapper materialMapper;

    public void ensureDefaults(Long editionId, Long operatorId, LocalDateTime now) {
        EditionWorkConfigDO config = configMapper.selectByEditionId(editionId);
        if (config == null) {
            EditionWorkConfigDO created = new EditionWorkConfigDO();
            created.setEditionId(editionId);
            created.setMaterialVersion(1);
            created.setRubricVersion(0);
            created.setCreatedAt(now);
            created.setCreatedBy(operatorId);
            created.setUpdatedAt(now);
            created.setUpdatedBy(operatorId);
            try {
                configMapper.insert(created);
                config = created;
            } catch (DuplicateKeyException exception) {
                config = configMapper.selectByEditionId(editionId);
            }
        }
        if (config == null) {
            throw new IllegalStateException("动态作品材料配置创建失败");
        }

        Set<String> existingNames = materialMapper.selectActiveByConfigId(config.getId())
                .stream()
                .map(EditionWorkMaterialDO::getMaterialName)
                .collect(Collectors.toSet());
        for (EditionWorkMaterialDO material : defaults(config.getId(), operatorId, now)) {
            if (existingNames.contains(material.getMaterialName())) {
                continue;
            }
            try {
                materialMapper.insert(material);
            } catch (DuplicateKeyException ignored) {
                // Another transaction created the same active material first.
            }
        }
    }

    public boolean hasConfig(Long editionId) {
        return configMapper.selectByEditionId(editionId) != null;
    }

    private List<EditionWorkMaterialDO> defaults(
            Long configId,
            Long operatorId,
            LocalDateTime now
    ) {
        return List.of(
                material(configId, "作品主文件", "FILE", 1,
                        "pdf,doc,docx", 50L * 1024L * 1024L, null,
                        operatorId, now),
                material(configId, "代码包", "FILE", 2,
                        "zip", 500L * 1024L * 1024L, null,
                        operatorId, now),
                material(configId, "演示视频", "URL", 3,
                        null, null, 1000,
                        operatorId, now),
                material(configId, "代码仓库", "URL", 4,
                        null, null, 500,
                        operatorId, now)
        );
    }

    private EditionWorkMaterialDO material(
            Long configId,
            String name,
            String type,
            int sortNo,
            String extensions,
            Long maxFileSizeBytes,
            Integer maxLength,
            Long operatorId,
            LocalDateTime now
    ) {
        EditionWorkMaterialDO material = new EditionWorkMaterialDO();
        material.setConfigId(configId);
        material.setMaterialName(name);
        material.setMaterialType(type);
        material.setMaterialMode("OPTIONAL");
        material.setVisibility("BLIND_REVIEW");
        material.setSortNo(sortNo);
        material.setAllowedExtensions(extensions);
        material.setMaxFileSizeBytes(maxFileSizeBytes);
        material.setMaxLength(maxLength);
        material.setCreatedAt(now);
        material.setCreatedBy(operatorId);
        material.setUpdatedAt(now);
        material.setUpdatedBy(operatorId);
        material.setDeleted(0);
        material.setVersion(0);
        return material;
    }
}
