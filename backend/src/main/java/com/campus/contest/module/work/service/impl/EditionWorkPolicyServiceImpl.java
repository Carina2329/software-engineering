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

/**
 * 届次作品材料配置服务（EP-109～EP-111；名字里虽有 Policy，真正读写的是
 * {@code edition_work_config} 与 {@code edition_work_material}，不是历史遗留的
 * {@code edition_work_policy}/{@code work_content_lock}，答辩时不要按类名误讲或误删）。
 *
 * <p><b>业务比喻：</b>这是管理员给某届次作品提交准备的“材料清单模板”。每行规定材料名称、
 * 是上传文件还是填链接、是否禁用、排序、允许的扩展名/大小或链接长度，以及该材料给谁看：
 * BLIND_REVIEW（盲评可见）或 ADMIN_ONLY（仅管理端）。学生首次创建草稿时会把这份清单复制成
 * 动态材料快照并冻结，之后管理员再改模板也不会改变历史作品。</p>
 *
 * <p><b>整体保存语义：</b>更新接口收到的是该届次“此刻完整材料清单”，不是逐条增量：
 * 已存在的同名项更新、清单里没有的旧项软删除、新名字新增。整个差异合并、配置版本递增、
 * 审计在同一数据库事务里完成；任何一步失败全部回滚，不会留下半套清单。</p>
 *
 * <p><b>三重并发保护：</b>配置行 FOR UPDATE 串行化同一届次的写者；请求 material_version
 * 必须等于数据库当前版本（乐观锁）；每个材料行更新还带自己的 version 条件。
 * 同一幂等键同请求指纹 24 小时内直接返回首次结果，避免网络重试重复递增版本。</p>
 *
 * <p><b>冻结边界：</b>一旦该届次已有学生草稿，{@code material_frozen_at} 非空，
 * 任何模板修改都被拒绝；学生端只看到非 DISABLED 的材料，管理端可看到停用项。</p>
 */
@Service
@RequiredArgsConstructor
public class EditionWorkPolicyServiceImpl implements EditionWorkPolicyService {

    /** 业务时间按北京时间理解并输出 +08:00 偏移。 */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final ZoneOffset BUSINESS_OFFSET = ZoneOffset.ofHours(8);
    /** 成功写操作的幂等结果保留 24 小时。 */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    /** 每届次最多 20 项动态材料，前端排序号也限定 1～20。 */
    private static final int MAX_MATERIALS = 20;
    /** 单个文件材料允许配置的最大体积 5 GiB。 */
    private static final long MAX_FILE_BYTES = 5L * 1024L * 1024L * 1024L;
    /** 链接材料默认及允许配置的最大长度 1000 字符。 */
    private static final int MAX_URL_LENGTH = 1000;
    /** 材料种类只允许 FILE（上传附件）或 URL（外部链接）。 */
    private static final Set<String> MATERIAL_TYPES = Set.of("FILE", "URL");
    /** 可见性只允许盲评可见或仅管理员可见，不能由前端随意自定义。 */
    private static final Set<String> VISIBILITIES = Set.of(
            "BLIND_REVIEW", "ADMIN_ONLY"
    );
    /** 文件扩展名白名单；先小写、去空项再校验，未知扩展名直接拒绝。 */
    private static final Set<String> SUPPORTED_FILE_EXTENSIONS = Set.of(
            "pdf", "doc", "docx", "zip", "xls", "xlsx", "ppt", "pptx",
            "png", "jpg", "jpeg", "gif", "mp4"
    );

    /** 读取/锁定届次作品配置主表（material_version、material_frozen_at）。 */
    private final EditionWorkConfigMapper configMapper;
    /** 读写动态材料定义行；删除是逻辑删除，版本逐行递增。 */
    private final EditionWorkMaterialMapper materialMapper;
    /** 管理端确认届次存在。 */
    private final ContestEditionMapper editionMapper;
    /** 学生端按当前访问范围查“可见的届次”，不直接凭 editionId 返回配置。 */
    private final ContestAccessMapper accessMapper;
    /** 校验当前用户对目标届次有赛事管理权限。 */
    private final ContestAuthorizationService authorizationService;
    /** 取当前登录操作人 ID。 */
    private final CurrentUserProvider currentUserProvider;
    /** 幂等执行服务：用户 + 操作名 + 幂等键 + 请求指纹。 */
    private final IdempotencyService idempotencyService;
    /** 作品域审计服务，与业务写同事务。 */
    private final WorkAuditService auditService;
    /** 编程式事务，保证清单差异、版本、审计原子提交或一起回滚。 */
    private final TransactionTemplate transactionTemplate;
    /** 可注入时钟，测试可冻结“当前时间”。 */
    private final Clock clock;

    /**
     * 学生/普通用户读取某届次可填写的动态材料政策。
     * 先用当前访问范围查届次，不可见按 404；没有配置返回空响应。
     * 只返回 material_mode != DISABLED 的启用定义，已停用材料不出现在学生表单。
     */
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

    /**
     * 管理端读取完整动态材料配置：需届次存在且有管理权限。
     * 与学生端不同，这里保留 DISABLED 项，方便管理员重新启用或编辑。
     */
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

    /**
     * 整体保存某届次的动态材料清单（管理端，幂等）。
     *
     * <p>流程：基础参数/权限 → normalizeMaterials 逐项校验并生成稳定指纹 →
     * 幂等服务包住事务 → doUpdate 做差异合并。material_version 初值 0；
     * 请求体 null、版本为负、缺幂等键都在进入事务前拒绝。</p>
     *
     * @param editionId       目标届次
     * @param request         完整材料列表与期望版本
     * @param idempotencyKey  客户端为一次逻辑保存生成的唯一键
     * @return 保存后的完整配置，包含递增后的版本与冻结信息
     */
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

    /**
     * 整体保存的事务核心（“拉链式对账更新”）。
     *
     * <p>先 FOR UPDATE 锁配置行；记录不存在时只接受 expectedVersion=0 并创建版本 0 的主配置。
     * 再核对版本与冻结状态。对每个请求项：同名旧项更新（带行版本），找不到则插入；
     * 对每个旧项：本次清单里没有的名字做逻辑删除。最后把主配置 material_version + 1
     * 并写审计。任一行 version 不匹配都会抛冲突，由事务整体回滚。</p>
     */
    private EditionWorkPolicyVO doUpdate(
            Long editionId,
            Integer expectedVersion,
            List<NormalizedMaterial> requested,
            Long operatorId
    ) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        EditionWorkConfigDO config = configMapper.selectByEditionIdForUpdate(editionId);
        // 首次保存：只有页面认为“尚无配置（version=0）”才允许创建主行，防抢先覆盖已存在配置。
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
        // 只要已有任何学生草稿使用过模板，管理员就不能再改，历史快照与模板从此解耦。
        if (config.getMaterialFrozenAt() != null) {
            throw conflict("该届次已有作品草稿，作品材料配置已冻结");
        }

        List<EditionWorkMaterialDO> existing =
                materialMapper.selectActiveByConfigIdForUpdate(config.getId());
        // 以“材料名称”作为对账业务主键：请求里同名视为更新，未出现的旧名称视为删除。
        Map<String, EditionWorkMaterialDO> existingByName = existing.stream()
                .collect(Collectors.toMap(
                        EditionWorkMaterialDO::getMaterialName,
                        Function.identity()
                ));
        Set<String> requestedNames = requested.stream()
                .map(NormalizedMaterial::name)
                .collect(Collectors.toSet());

        // 第一步：新增或更新本次请求中出现的项。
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

        // 第二步：旧清单有、本次完整清单没有的项，软删除以保留历史可追溯性。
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

        // 第三步：主配置版本 +1，作为整份清单的乐观锁；审计与这些写共享同一事务。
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

    /** 插入一条全新材料定义；新行 version=0，公共字段由 {@link #applyMaterial} 填充。 */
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

    /** 把规范化后的材料字段同时套到新/旧实体上，避免插入与更新出现字段口径不一致。 */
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

    /**
     * 逐项校验并规范化完整材料清单，是配置安全的入口。
     *
     * <p>规则：最多 20 项；名称必填且去重；type 仅 FILE/URL；mode 由枚举解析；
     * visibility 仅 BLIND_REVIEW/ADMIN_ONLY；sort_no 1～20 且不可重复。
     * FILE 必须有 1～20 个白名单扩展名、默认最大 5 GiB、限制 [1,5 GiB]，清空 URL 字段；
     * URL 默认及限制最大 1000 字符，清空 FILE 字段。这样数据库行不会同时残留两套无关限制。</p>
     *
     * <p>输出是不可变列表，既用于事务内写入，也用于构造幂等指纹；相同语义的请求字段顺序不影响每个值，
     * 但清单本身顺序作为整体请求内容参与指纹。</p>
     */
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
            // 两类材料互斥：FILE 只保留文件限制，URL 只保留链接长度限制。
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

    /** 组装配置响应 VO；ID 用字符串防前端大整数精度丢失，时间转为带 +08:00 的偏移时间。 */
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

    /** 尚无配置时的合法空结果：材料版本/评分版本均为 0、未冻结、材料为空。 */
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

    /**
     * 构造幂等请求指纹：届次 + 期望版本 + 规范化后的完整材料清单。
     * 同一幂等键若被拿去提交另一份清单，指纹不同会被幂等服务拒绝，避免“拿旧键改新内容”。
     */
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

    /** 解析材料模式；枚举解析失败统一转换为 INVALID_PARAM，不把内部异常暴露给前端。 */
    private WorkMaterialMode parseMode(String value) {
        try {
            return WorkMaterialMode.parse(value);
        } catch (IllegalArgumentException exception) {
            throw invalidParam("material_mode 参数非法");
        }
    }

    /** 枚举文本先 trim + 转大写再按白名单校验，既接受大小写差异又拒绝未知值。 */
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

    /**
     * 把逗号分隔的扩展名规范化为小写、去重、无空项的白名单字符串。
     * 例：" PDF, docx,pdf " → "pdf,docx"；必须 1～20 个、最终字符串不超过 128 字符。
     * 使用 HashSet 后 join，顺序不作为业务语义；拒绝 .exe 等不在白名单的扩展名。
     */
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

    /** 必填文本去首尾空白，校验 1～maxLength 字符；错误信息带字段名。 */
    private String requiredText(String value, String field, int maxLength) {
        String normalized = value == null ? null : value.trim();
        if (normalized == null || normalized.isBlank() || normalized.length() > maxLength) {
            throw invalidParam(field + " 长度必须为 1-" + maxLength);
        }
        return normalized;
    }

    /** 管理端确认届次存在，不存在按 404；学生端另走 accessMapper 范围查询。 */
    private ContestEditionDO requireEdition(Long editionId) {
        ContestEditionDO edition = editionId == null ? null : editionMapper.selectById(editionId);
        if (edition == null) {
            throw notFound("届次不存在");
        }
        return edition;
    }

    /** 版本号等领域整数必须非负；null/负数属于客户端参数错误。 */
    private void requireNonNegative(Integer value, String field) {
        if (value == null || value < 0) {
            throw invalidParam(field + " 必须为非负整数");
        }
    }

    /** Idempotency-Key 必须是 1～64 位非空字符串。 */
    private void requireIdempotencyKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
    }

    /** 数据库本地时间按北京时间加 +08:00；null 保持 null 表示尚未冻结。 */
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

    /**
     * 规范化后的材料值对象：字段已经全部通过类型/长度/范围校验。
     * FILE 时 maxLength 为 null；URL 时 allowedExtensions、maxFileSizeBytes 为 null。
     */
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
