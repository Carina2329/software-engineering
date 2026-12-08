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
import com.campus.contest.module.work.entity.EditionWorkPolicyDO;
import com.campus.contest.module.work.enums.WorkMaterialMode;
import com.campus.contest.module.work.mapper.EditionWorkPolicyMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.module.work.service.EditionWorkPolicyService;
import com.campus.contest.module.work.service.WorkAuditService;
import com.campus.contest.module.work.vo.EditionWorkPolicyVO;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EditionWorkPolicyServiceImpl implements EditionWorkPolicyService {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    private static final int MAX_EXTENSIONS_LENGTH = 128;
    private static final int MAX_FILE_MB = 5000;
    private static final int MAX_URL_LENGTH = 1000;

    private final EditionWorkPolicyMapper policyMapper;
    private final WorkSubmissionMapper submissionMapper;
    private final ContestEditionMapper editionMapper;
    private final ContestAccessMapper accessMapper;
    private final ContestAuthorizationService authorizationService;
    private final CurrentUserProvider currentUserProvider;
    private final IdempotencyService idempotencyService;
    private final WorkAuditService auditService;
    private final TransactionTemplate transactionTemplate;

    @Override
    public EditionWorkPolicyVO getStudentPolicy(Long editionId) {
        ContestAccessCriteria criteria = authorizationService.currentAccessCriteria();
        criteria.setEditionId(editionId);
        ContestEditionDO edition = accessMapper.selectEditionById(criteria);
        if (edition == null) {
            throw notFound("届次不存在或对当前用户不可见");
        }
        EditionWorkPolicyDO policy = requirePolicy(editionId);
        return EditionWorkPolicyVO.fromStudent(
                policy,
                submissionMapper.countByEdition(editionId) > 0
        );
    }

    @Override
    public EditionWorkPolicyVO getManagePolicy(Long editionId) {
        ContestEditionDO edition = requireEdition(editionId);
        authorizationService.requireContestEventManageable(edition);
        return response(requirePolicy(editionId));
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
        requireVersion(request.getVersion());
        requireIdempotencyKey(idempotencyKey);
        ContestEditionDO edition = requireEdition(editionId);
        authorizationService.requireContestEventManageable(edition);
        NormalizedPolicy values = normalize(request);
        Long operatorId = currentUserProvider.requireUserId();
        Map<String, Object> fingerprint = fingerprint(editionId, values);
        return idempotencyService.execute(
                new IdempotencyScope(IdempotencyScope.PrincipalType.USER, String.valueOf(operatorId)),
                "WORK_POLICY_UPDATE",
                idempotencyKey,
                fingerprint,
                IDEMPOTENCY_TTL,
                EditionWorkPolicyVO.class,
                () -> transactionTemplate.execute(status ->
                        doUpdate(editionId, request.getVersion(), values, operatorId)
                )
        );
    }

    private EditionWorkPolicyVO doUpdate(
            Long editionId,
            Integer expectedVersion,
            NormalizedPolicy values,
            Long operatorId
    ) {
        EditionWorkPolicyDO locked = policyMapper.selectByEditionIdForUpdate(editionId);
        if (locked == null) {
            throw notFound("届次作品材料配置不存在");
        }
        if (!Objects.equals(locked.getVersion(), expectedVersion)) {
            throw conflict("数据已被他人修改，请刷新后重试");
        }
        if (submissionMapper.countByEdition(editionId) > 0) {
            throw conflict("该届次已有作品数据，作品材料配置已冻结");
        }
        LocalDateTime now = LocalDateTime.now(BUSINESS_ZONE);
        int updated = policyMapper.update(
                null,
                Wrappers.<EditionWorkPolicyDO>lambdaUpdate()
                        .eq(EditionWorkPolicyDO::getId, locked.getId())
                        .eq(EditionWorkPolicyDO::getVersion, expectedVersion)
                        .set(EditionWorkPolicyDO::getMainMaterialMode, values.mainMode())
                        .set(EditionWorkPolicyDO::getMainMaterialName, values.mainName())
                        .set(EditionWorkPolicyDO::getMainMaterialExtensions, values.mainExtensions())
                        .set(EditionWorkPolicyDO::getMainMaterialMaxMb, values.mainMaxMb())
                        .set(EditionWorkPolicyDO::getCodeArchiveMode, values.codeMode())
                        .set(EditionWorkPolicyDO::getCodeArchiveExtensions, values.codeExtensions())
                        .set(EditionWorkPolicyDO::getCodeArchiveMaxMb, values.codeMaxMb())
                        .set(EditionWorkPolicyDO::getDemoVideoMode, values.videoMode())
                        .set(EditionWorkPolicyDO::getDemoVideoMaxLength, values.videoMaxLength())
                        .set(EditionWorkPolicyDO::getGitRepoMode, values.repoMode())
                        .set(EditionWorkPolicyDO::getGitRepoMaxLength, values.repoMaxLength())
                        .set(EditionWorkPolicyDO::getUpdatedAt, now)
                        .set(EditionWorkPolicyDO::getUpdatedBy, operatorId)
                        .set(EditionWorkPolicyDO::getVersion, expectedVersion + 1)
        );
        if (updated != 1) {
            throw conflict("数据已被他人修改，请刷新后重试");
        }
        auditService.record(operatorId, "WORK_POLICY_UPDATE", Map.of(
                "edition_id", String.valueOf(editionId),
                "version", expectedVersion + 1
        ));
        return response(policyMapper.selectByEditionId(editionId));
    }

    private EditionWorkPolicyVO response(EditionWorkPolicyDO policy) {
        return EditionWorkPolicyVO.from(
                policy,
                submissionMapper.countByEdition(policy.getEditionId()) > 0
        );
    }

    private EditionWorkPolicyDO requirePolicy(Long editionId) {
        EditionWorkPolicyDO policy = policyMapper.selectByEditionId(editionId);
        if (policy == null) {
            throw notFound("届次作品材料配置不存在");
        }
        return policy;
    }

    private ContestEditionDO requireEdition(Long editionId) {
        ContestEditionDO edition = editionId == null ? null : editionMapper.selectById(editionId);
        if (edition == null) {
            throw notFound("届次不存在");
        }
        return edition;
    }

    private NormalizedPolicy normalize(EditionWorkPolicyUpdateRequest request) {
        WorkMaterialMode mainMode = parseMode(request.getMainMaterialMode(), "main_material_mode");
        WorkMaterialMode codeMode = parseMode(request.getCodeArchiveMode(), "code_archive_mode");
        WorkMaterialMode videoMode = parseMode(request.getDemoVideoMode(), "demo_video_mode");
        WorkMaterialMode repoMode = parseMode(request.getGitRepoMode(), "git_repo_mode");

        String mainName = mainMode == WorkMaterialMode.DISABLED
                ? null : requiredText(request.getMainMaterialName(), "main_material_name", 64);
        String mainExtensions = mainMode == WorkMaterialMode.DISABLED
                ? null : normalizeExtensions(request.getMainMaterialExtensions());
        if (mainExtensions != null
                && !Set.of("pdf", "doc", "docx").containsAll(
                        Arrays.asList(mainExtensions.split(","))
                )) {
            throw invalidParam("main_material_extensions 只允许 pdf、doc、docx");
        }
        Integer mainMaxMb = mainMode == WorkMaterialMode.DISABLED
                ? null : validFileMb(request.getMainMaterialMaxMb(), "main_material_max_mb");

        String codeExtensions = codeMode == WorkMaterialMode.DISABLED
                ? null : normalizeExtensions(request.getCodeArchiveExtensions());
        if (codeExtensions != null && !Set.of(codeExtensions.split(",")).equals(Set.of("zip"))) {
            throw invalidParam("code_archive_extensions 一期只允许 zip");
        }
        Integer codeMaxMb = codeMode == WorkMaterialMode.DISABLED
                ? null : validFileMb(request.getCodeArchiveMaxMb(), "code_archive_max_mb");

        Integer videoMaxLength = videoMode == WorkMaterialMode.DISABLED
                ? null : validUrlLength(request.getDemoVideoMaxLength(), "demo_video_max_length");
        Integer repoMaxLength = repoMode == WorkMaterialMode.DISABLED
                ? null : validUrlLength(request.getGitRepoMaxLength(), "git_repo_max_length");

        return new NormalizedPolicy(
                mainMode.name(), mainName, mainExtensions, mainMaxMb,
                codeMode.name(), codeExtensions, codeMaxMb,
                videoMode.name(), videoMaxLength,
                repoMode.name(), repoMaxLength
        );
    }

    private WorkMaterialMode parseMode(String value, String field) {
        try {
            return WorkMaterialMode.parse(value);
        } catch (IllegalArgumentException exception) {
            throw invalidParam(field + " 参数非法");
        }
    }

    private String normalizeExtensions(String value) {
        if (value == null || value.isBlank()) {
            throw invalidParam("启用文件材料时必须配置 extensions");
        }
        Set<String> values = Arrays.stream(value.split(","))
                .map(String::trim)
                .map(item -> item.toLowerCase(Locale.ROOT))
                .filter(item -> !item.isBlank())
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        if (values.isEmpty()) {
            throw invalidParam("extensions 不能为空");
        }
        String normalized = String.join(",", values);
        if (normalized.length() > MAX_EXTENSIONS_LENGTH) {
            throw invalidParam("extensions 不能超过 128 个字符");
        }
        return normalized;
    }

    private Integer validFileMb(Integer value, String field) {
        if (value == null || value < 1 || value > MAX_FILE_MB) {
            throw invalidParam(field + " 必须在 1-" + MAX_FILE_MB + " 之间");
        }
        return value;
    }

    private Integer validUrlLength(Integer value, String field) {
        if (value == null || value < 1 || value > MAX_URL_LENGTH) {
            throw invalidParam(field + " 必须在 1-" + MAX_URL_LENGTH + " 之间");
        }
        return value;
    }

    private String requiredText(String value, String field, int maxLength) {
        if (value == null || value.isBlank() || value.trim().length() > maxLength) {
            throw invalidParam(field + " 长度必须为 1-" + maxLength);
        }
        return value.trim();
    }

    private Map<String, Object> fingerprint(Long editionId, NormalizedPolicy values) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("edition_id", String.valueOf(editionId));
        result.put("main_mode", values.mainMode());
        result.put("main_name", values.mainName());
        result.put("main_extensions", values.mainExtensions());
        result.put("main_max_mb", values.mainMaxMb());
        result.put("code_mode", values.codeMode());
        result.put("code_extensions", values.codeExtensions());
        result.put("code_max_mb", values.codeMaxMb());
        result.put("video_mode", values.videoMode());
        result.put("video_max_length", values.videoMaxLength());
        result.put("repo_mode", values.repoMode());
        result.put("repo_max_length", values.repoMaxLength());
        return result;
    }

    private void requireVersion(Integer version) {
        if (version == null || version < 0) {
            throw invalidParam("version 必须为非负整数");
        }
    }

    private void requireIdempotencyKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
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

    private record NormalizedPolicy(
            String mainMode,
            String mainName,
            String mainExtensions,
            Integer mainMaxMb,
            String codeMode,
            String codeExtensions,
            Integer codeMaxMb,
            String videoMode,
            Integer videoMaxLength,
            String repoMode,
            Integer repoMaxLength
    ) {
    }
}
