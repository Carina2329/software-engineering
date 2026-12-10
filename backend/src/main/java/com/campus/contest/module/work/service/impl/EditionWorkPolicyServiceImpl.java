package com.campus.contest.module.work.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.work.dto.EditionWorkPolicyUpdateRequest;
import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import com.campus.contest.module.work.entity.EditionWorkMaterialDO;
import com.campus.contest.module.work.enums.WorkMaterialMode;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.EditionWorkMaterialMapper;
import com.campus.contest.module.work.service.EditionWorkPolicyService;
import com.campus.contest.module.work.service.WorkAuditService;
import com.campus.contest.module.work.vo.EditionWorkMaterialVO;
import com.campus.contest.module.work.vo.EditionWorkPolicyVO;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EditionWorkPolicyServiceImpl implements EditionWorkPolicyService {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final ZoneOffset BUSINESS_OFFSET = ZoneOffset.ofHours(8);
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    private static final int MAX_MATERIALS = 20;
    private static final long MAX_FILE_BYTES = 5L * 1024L * 1024L * 1024L;
    private static final int MAX_URL_LENGTH = 1000;
    private static final Set<String> MATERIAL_TYPES = Set.of("FILE", "URL");
    private static final Set<String> VISIBILITIES = Set.of(
            "BLIND_REVIEW", "ADMIN_ONLY"
    );
    private static final Set<String> SUPPORTED_FILE_EXTENSIONS = Set.of(
            "pdf", "doc", "docx", "zip", "xls", "xlsx", "ppt", "pptx",
            "png", "jpg", "jpeg", "gif", "mp4"
    );

    private final EditionWorkConfigMapper configMapper;
    private final EditionWorkMaterialMapper materialMapper;
    private final ContestEditionMapper editionMapper;
    private final ContestAccessMapper accessMapper;
    private final ContestAuthorizationService authorizationService;
    private final CurrentUserProvider currentUserProvider;
    private final IdempotencyService idempotencyService;
    private final WorkAuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Override
    public EditionWorkPolicyVO getStudentPolicy(Long editionId) {
        ContestAccessCriteria criteria = authorizationService.currentAccessCriteria();
        criteria.setEditionId(editionId);
        ContestEditionDO edition = accessMapper.selectEditionById(criteria);
        if (edition == null) {
            throw notFound("届次不存在或对当前用户不可见");
        }
        EditionWorkConfigDO config = configMapper.selectByEditionId(editionId);
        if (config == null) {
            return emptyResponse(editionId);
        }
        List<EditionWorkMaterialDO> materials =
                materialMapper.selectActiveByConfigId(config.getId()).stream()
                        .filter(material -> WorkMaterialMode.parse(material.getMaterialMode())
                                != WorkMaterialMode.DISABLED)
                        .toList();
        return response(config, materials);
    }

    @Override
    public EditionWorkPolicyVO getManagePolicy(Long editionId) {
        ContestEditionDO edition = requireEdition(editionId);
        authorizationService.requireContestEventManageable(edition);
        EditionWorkConfigDO config = configMapper.selectByEditionId(editionId);
        if (config == null) {
            return emptyResponse(editionId);
        }
        return response(config, materialMapper.selectActiveByConfigId(config.getId()));
    }

    @Override
    public EditionWorkPolicyVO update(
            Long editionId,
            EditionWorkPolicyUpdateRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        requireNonNegative(request.getMaterialVersion(), "material_version");
        requireIdempotencyKey(idempotencyKey);
        ContestEditionDO edition = requireEdition(editionId);
        authorizationService.requireContestEventManageable(edition);
        List<NormalizedMaterial> materials = normalizeMaterials(request.getMaterials());
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = fingerprint(
                editionId, request.getMaterialVersion(), materials
        );
        return idempotencyService.execute(
                new IdempotencyScope(
                        IdempotencyScope.PrincipalType.USER,
                        String.valueOf(operatorId)
                ),
                "WORK_MATERIAL_POLICY_UPDATE",
                idempotencyKey,
                fingerprint,
                IDEMPOTENCY_TTL,
                EditionWorkPolicyVO.class,
                () -> transactionTemplate.execute(status ->
                        doUpdate(
                                editionId,
                                request.getMaterialVersion(),
                                materials,
                                operatorId
                        )
                )
        );
    }

    private EditionWorkPolicyVO doUpdate(
            Long editionId,
            Integer expectedVersion,
            List<NormalizedMaterial> requested,
            Long operatorId
    ) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        EditionWorkConfigDO config = configMapper.selectByEditionIdForUpdate(editionId);
        if (config == null) {
            if (expectedVersion != 0) {
                throw conflict("材料配置版本冲突，请刷新后重试");
            }
            config = new EditionWorkConfigDO();
            config.setEditionId(editionId);
            config.setMaterialVersion(0);
            config.setRubricVersion(0);
            config.setCreatedAt(now);
            config.setCreatedBy(operatorId);
            config.setUpdatedAt(now);
            config.setUpdatedBy(operatorId);
            configMapper.insert(config);
        }
        if (!Objects.equals(config.getMaterialVersion(), expectedVersion)) {
            throw conflict("材料配置版本冲突，请刷新后重试");
        }
        if (config.getMaterialFrozenAt() != null) {
            throw conflict("该届次已有作品草稿，作品材料配置已冻结");
        }

        List<EditionWorkMaterialDO> existing =
                materialMapper.selectActiveByConfigIdForUpdate(config.getId());
        Map<String, EditionWorkMaterialDO> existingByName = existing.stream()
                .collect(Collectors.toMap(
                        EditionWorkMaterialDO::getMaterialName,
                        Function.identity()
                ));
        Set<String> requestedNames = requested.stream()
                .map(NormalizedMaterial::name)
                .collect(Collectors.toSet());

        for (NormalizedMaterial item : requested) {
            EditionWorkMaterialDO current = existingByName.get(item.name());
            if (current == null) {
                insertMaterial(config.getId(), item, operatorId, now);
            } else {
                applyMaterial(current, item, operatorId, now);
                int updated = materialMapper.update(
                        null,
                        Wrappers.<EditionWorkMaterialDO>lambdaUpdate()
                                .eq(EditionWorkMaterialDO::getId, current.getId())
                                .eq(EditionWorkMaterialDO::getVersion, current.getVersion())
                                .set(EditionWorkMaterialDO::getMaterialName, item.name())
                                .set(EditionWorkMaterialDO::getMaterialType, item.type())
                                .set(EditionWorkMaterialDO::getMaterialMode, item.mode())
                                .set(EditionWorkMaterialDO::getVisibility, item.visibility())
                                .set(EditionWorkMaterialDO::getSortNo, item.sortNo())
                                .set(EditionWorkMaterialDO::getAllowedExtensions,
                                        item.allowedExtensions())
                                .set(EditionWorkMaterialDO::getMaxFileSizeBytes,
                                        item.maxFileSizeBytes())
                                .set(EditionWorkMaterialDO::getMaxLength, item.maxLength())
                                .set(EditionWorkMaterialDO::getUpdatedAt, now)
                                .set(EditionWorkMaterialDO::getUpdatedBy, operatorId)
                                .set(EditionWorkMaterialDO::getVersion,
                                        current.getVersion() + 1)
                );
                if (updated != 1) {
                    throw conflict("材料配置已变化，请刷新后重试");
                }
            }
        }

        for (EditionWorkMaterialDO current : existing) {
            if (requestedNames.contains(current.getMaterialName())) {
                continue;
            }
            int deleted = materialMapper.update(
                    null,
                    Wrappers.<EditionWorkMaterialDO>lambdaUpdate()
                            .eq(EditionWorkMaterialDO::getId, current.getId())
                            .eq(EditionWorkMaterialDO::getVersion, current.getVersion())
                            .set(EditionWorkMaterialDO::getDeleted, 1)
                            .set(EditionWorkMaterialDO::getDeletedAt, now)
                            .set(EditionWorkMaterialDO::getUpdatedAt, now)
                            .set(EditionWorkMaterialDO::getUpdatedBy, operatorId)
                            .set(EditionWorkMaterialDO::getVersion,
                                    current.getVersion() + 1)
            );
            if (deleted != 1) {
                throw conflict("材料配置已变化，请刷新后重试");
            }
        }

        int updatedConfig = configMapper.update(
                null,
                Wrappers.<EditionWorkConfigDO>lambdaUpdate()
                        .eq(EditionWorkConfigDO::getId, config.getId())
                        .eq(EditionWorkConfigDO::getMaterialVersion, expectedVersion)
                        .set(EditionWorkConfigDO::getMaterialVersion, expectedVersion + 1)
                        .set(EditionWorkConfigDO::getUpdatedAt, now)
                        .set(EditionWorkConfigDO::getUpdatedBy, operatorId)
        );
        if (updatedConfig != 1) {
            throw conflict("材料配置已变化，请刷新后重试");
        }
        auditService.record(operatorId, "WORK_MATERIAL_POLICY_UPDATE", Map.of(
                "edition_id", String.valueOf(editionId),
                "material_version", expectedVersion + 1,
                "material_count", requested.size()
        ));
        return response(
                configMapper.selectByEditionId(editionId),
                materialMapper.selectActiveByConfigId(config.getId())
        );
    }

    private void insertMaterial(
            Long configId,
            NormalizedMaterial item,
            Long operatorId,
            LocalDateTime now
    ) {
        EditionWorkMaterialDO entity = new EditionWorkMaterialDO();
        entity.setConfigId(configId);
        applyMaterial(entity, item, operatorId, now);
        entity.setCreatedAt(now);
        entity.setCreatedBy(operatorId);
        entity.setDeleted(0);
        entity.setVersion(0);
        materialMapper.insert(entity);
    }

    private void applyMaterial(
            EditionWorkMaterialDO entity,
            NormalizedMaterial item,
            Long operatorId,
            LocalDateTime now
    ) {
        entity.setMaterialName(item.name());
        entity.setMaterialType(item.type());
        entity.setMaterialMode(item.mode());
        entity.setVisibility(item.visibility());
        entity.setSortNo(item.sortNo());
        entity.setAllowedExtensions(item.allowedExtensions());
        entity.setMaxFileSizeBytes(item.maxFileSizeBytes());
        entity.setMaxLength(item.maxLength());
        entity.setUpdatedAt(now);
        entity.setUpdatedBy(operatorId);
    }

    private List<NormalizedMaterial> normalizeMaterials(
            List<EditionWorkPolicyUpdateRequest.MaterialRequest> input
    ) {
        if (input == null) {
            throw invalidParam("materials 不能为空");
        }
        if (input.size() > MAX_MATERIALS) {
            throw invalidParam("每届次最多配置 20 项材料");
        }
        Set<String> names = new HashSet<>();
        Set<Integer> sortNumbers = new HashSet<>();
        List<NormalizedMaterial> result = new ArrayList<>();
        for (EditionWorkPolicyUpdateRequest.MaterialRequest item : input) {
            if (item == null) {
                throw invalidParam("材料项不能为空");
            }
            String name = requiredText(item.getMaterialName(), "material_name", 100);
            if (!names.add(name)) {
                throw invalidParam("材料名称不能重复");
            }
            String type = enumText(
                    item.getMaterialType(), "material_type", MATERIAL_TYPES
            );
            String mode = parseMode(item.getMaterialMode()).name();
            String visibility = enumText(
                    item.getVisibility(), "visibility", VISIBILITIES
            );
            if (item.getSortNo() == null
                    || item.getSortNo() < 1
                    || item.getSortNo() > MAX_MATERIALS) {
                throw invalidParam("sort_no 必须在 1-20 之间");
            }
            if (!sortNumbers.add(item.getSortNo())) {
                throw invalidParam("sort_no 不能重复");
            }
            String extensions = null;
            Long maxFileSizeBytes = null;
            Integer maxLength = null;
            if ("FILE".equals(type)) {
                extensions = normalizeExtensions(item.getAllowedExtensions());
                maxFileSizeBytes = item.getMaxFileSizeBytes() == null
                        ? MAX_FILE_BYTES : item.getMaxFileSizeBytes();
                if (maxFileSizeBytes < 1 || maxFileSizeBytes > MAX_FILE_BYTES) {
                    throw invalidParam("max_file_size_bytes 必须在 1-5 GiB 之间");
                }
            } else {
                maxLength = item.getMaxLength() == null
                        ? MAX_URL_LENGTH : item.getMaxLength();
                if (maxLength < 1 || maxLength > MAX_URL_LENGTH) {
                    throw invalidParam("max_length 必须在 1-1000 之间");
                }
            }
            result.add(new NormalizedMaterial(
                    name, type, mode, visibility, item.getSortNo(),
                    extensions, maxFileSizeBytes, maxLength
            ));
        }
        return List.copyOf(result);
    }

    private EditionWorkPolicyVO response(
            EditionWorkConfigDO config,
            List<EditionWorkMaterialDO> materials
    ) {
        List<EditionWorkMaterialVO> items = materials.stream()
                .map(material -> new EditionWorkMaterialVO(
                        String.valueOf(material.getId()),
                        material.getMaterialName(),
                        material.getMaterialType(),
                        material.getMaterialMode(),
                        material.getVisibility(),
                        material.getSortNo(),
                        material.getAllowedExtensions(),
                        material.getMaxFileSizeBytes(),
                        material.getMaxLength()
                ))
                .toList();
        return new EditionWorkPolicyVO(
                String.valueOf(config.getEditionId()),
                config.getMaterialVersion(),
                offset(config.getMaterialFrozenAt()),
                config.getRubricVersion(),
                offset(config.getRubricFrozenAt()),
                items
        );
    }

    private EditionWorkPolicyVO emptyResponse(Long editionId) {
        return new EditionWorkPolicyVO(
                String.valueOf(editionId),
                0,
                null,
                0,
                null,
                List.of()
        );
    }

    private Map<String, Object> fingerprint(
            Long editionId,
            Integer materialVersion,
            List<NormalizedMaterial> materials
    ) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("edition_id", String.valueOf(editionId));
        result.put("material_version", materialVersion);
        result.put("materials", materials);
        return result;
    }

    private WorkMaterialMode parseMode(String value) {
        try {
            return WorkMaterialMode.parse(value);
        } catch (IllegalArgumentException exception) {
            throw invalidParam("material_mode 参数非法");
        }
    }

    private String enumText(String value, String field, Set<String> allowed) {
        if (value == null) {
            throw invalidParam(field + " 不能为空");
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw invalidParam(field + " 参数非法");
        }
        return normalized;
    }

    private String normalizeExtensions(String value) {
        if (value == null || value.isBlank()) {
            throw invalidParam("FILE 材料必须配置 allowed_extensions");
        }
        Set<String> normalized = new HashSet<>();
        for (String item : value.split(",")) {
            String extension = item.trim().toLowerCase(Locale.ROOT);
            if (!extension.isBlank()) {
                if (!SUPPORTED_FILE_EXTENSIONS.contains(extension)) {
                    throw invalidParam("不支持的扩展名：" + extension);
                }
                normalized.add(extension);
            }
        }
        if (normalized.isEmpty() || normalized.size() > 20) {
            throw invalidParam("allowed_extensions 必须包含 1-20 个扩展名");
        }
        String result = String.join(",", normalized);
        if (result.length() > 128) {
            throw invalidParam("allowed_extensions 不能超过 128 个字符");
        }
        return result;
    }

    private String requiredText(String value, String field, int maxLength) {
        String normalized = value == null ? null : value.trim();
        if (normalized == null || normalized.isBlank() || normalized.length() > maxLength) {
            throw invalidParam(field + " 长度必须为 1-" + maxLength);
        }
        return normalized;
    }

    private ContestEditionDO requireEdition(Long editionId) {
        ContestEditionDO edition = editionId == null ? null : editionMapper.selectById(editionId);
        if (edition == null) {
            throw notFound("届次不存在");
        }
        return edition;
    }

    private void requireNonNegative(Integer value, String field) {
        if (value == null || value < 0) {
            throw invalidParam(field + " 必须为非负整数");
        }
    }

    private void requireIdempotencyKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
    }

    private OffsetDateTime offset(LocalDateTime value) {
        return value == null ? null : value.atOffset(BUSINESS_OFFSET);
    }

    private BizException invalidParam(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    private BizException conflict(String message) {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), message);
    }

    private BizException notFound(String message) {
        return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), message);
    }

    private record NormalizedMaterial(
            String name,
            String type,
            String mode,
            String visibility,
            int sortNo,
            String allowedExtensions,
            Long maxFileSizeBytes,
            Integer maxLength
    ) {
    }
}
