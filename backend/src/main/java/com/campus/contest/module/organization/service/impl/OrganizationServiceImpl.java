package com.campus.contest.module.organization.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.organization.dto.OrganizationCreateRequest;
import com.campus.contest.module.organization.dto.OrganizationPageQuery;
import com.campus.contest.module.organization.dto.OrganizationUpdateRequest;
import com.campus.contest.module.organization.entity.OrganizationDO;
import com.campus.contest.module.organization.mapper.OrganizationMapper;
import com.campus.contest.module.organization.model.EffectiveScope;
import com.campus.contest.module.organization.model.OrganizationType;
import com.campus.contest.module.organization.service.OrganizationScopeService;
import com.campus.contest.module.organization.service.OrganizationService;
import com.campus.contest.module.organization.vo.OrganizationCreatedVO;
import com.campus.contest.module.organization.vo.OrganizationItemVO;
import com.campus.contest.module.organization.vo.OrganizationPageVO;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.service.AuditLogService;
import com.campus.contest.module.system.service.DictionaryQueryService;
import com.campus.contest.module.system.vo.IdVersionVO;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 组织主档服务：维护学校、省级主办方、国家级主办方、平台四类组织。
 *
 * <p><b>组织是什么：</b>它是赛事、范围授权、学校归属的归属主体。类型决定省份规则：
 * SCHOOL 与 PROVINCE_ORGANIZER 必须填写有效省份；NATIONAL_ORGANIZER 与 PLATFORM 不能填省份。
 * 省份编码必须存在于启用中的 CN_PROVINCE 字典（走字典缓存服务，不直接查表）。</p>
 *
 * <p><b>权限口诀：</b>能看见 ≠ 能修改。列表/详情按 {@link EffectiveScope} 裁剪：全局范围看全部，
 * 组织范围只能看自己范围内的组织，看不到返回 404 不泄露存在性；但创建与 EP-089 修改要求
 * {@code scope.global()}，组织范围用户即使被授予 organization:update 功能权限也不能改自己的组织，
 * 否则会出现“自己给自己改状态/改归属”的提权风险。</p>
 *
 * <p><b>写一致性：</b>创建/修改必须带幂等键或沿用可选幂等键；操作人 + 操作名 + 幂等键 + 参数指纹
 * 防重复提交。事务内写主档并在同一事务写审计（修改记录 before/after），审计失败业务也回滚；
 * 修改用 version 乐观锁，旧页面覆盖会收到 BUSINESS_CONFLICT。</p>
 */
@Service
@RequiredArgsConstructor
public class OrganizationServiceImpl implements OrganizationService {

    /** 分页默认值：第 1 页、每页 20、最大 100。 */
    private static final int DEFAULT_PAGE = 1;
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;
    /** 组织状态：1 启用，0 停用；其他整数一律非法。 */
    private static final int ORGANIZATION_ACTIVE = 1;
    private static final int ORGANIZATION_DISABLED = 0;
    /** 幂等成功结果保留 24 小时。 */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    /** 省份使用公共字典 CN_PROVINCE，不用前端自由文本。 */
    private static final String PROVINCE_DICTIONARY = "CN_PROVINCE";

    /** 审计动作名，和模块名 ORGANIZATION 一起标识“创建/修改组织”。 */
    private static final String OP_CREATE = "ORGANIZATION_CREATE";
    private static final String OP_UPDATE = "ORGANIZATION_UPDATE";

    /** 组织主档表 Mapper。 */
    private final OrganizationMapper organizationMapper;
    /** 当前用户有效组织范围：global=true 或允许访问的 organizationIds 集合。 */
    private final OrganizationScopeService organizationScopeService;
    /** 省份字典校验，借助 Redis 快照加速并容忍 Redis 降级。 */
    private final DictionaryQueryService dictionaryQueryService;
    /** 幂等执行器。 */
    private final IdempotencyService idempotencyService;
    /** 系统操作审计服务。 */
    private final AuditLogService auditLogService;
    /** 当前登录用户 ID。 */
    private final CurrentUserProvider currentUserProvider;
    /** 编程式事务模板。 */
    private final TransactionTemplate transactionTemplate;
    /** 把审计 before/after 参数序列化为 JSON。 */
    private final ObjectMapper objectMapper;

    /**
     * 分页查询当前用户可见的组织主档（列表接口）。
     * 先读有效范围：非全局且没有任何组织 ID 时直接返回空页，连 SQL 都不发。
     * 查询条件 orgType/province_code 做格式与字典存在性校验，keyword 对编码或名称模糊匹配；
     * 非全局范围强制追加 id IN 范围条件，是数据范围在查询层的主要落点。按 id 升序分页。</p>
     */
    @Override
    public OrganizationPageVO pageOrganizations(OrganizationPageQuery query) {
        OrganizationPageQuery condition = query == null ? new OrganizationPageQuery() : query;
        int page = condition.getPage() == null ? DEFAULT_PAGE : condition.getPage();
        int size = condition.getSize() == null ? DEFAULT_SIZE : condition.getSize();
        if (page < 1) {
            throw invalidParam("page 必须大于等于 1");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw invalidParam("size 必须为 1-" + MAX_SIZE);
        }

        EffectiveScope scope = organizationScopeService.loadCurrentRequired();
        if (!scope.global()
                && scope.organizationIds().isEmpty()
                && scope.provinceCodes().isEmpty()) {
            return OrganizationPageVO.empty(page, size);
        }

        OrganizationType type = null;
        if (StringUtils.hasText(condition.getOrgType())) {
            type = parseOrganizationType(condition.getOrgType());
        }
        String provinceCode = null;
        if (StringUtils.hasText(condition.getProvinceCode())) {
            provinceCode = normalizeProvinceCode(condition.getProvinceCode());
            requireProvinceExists(provinceCode);
        }

        LambdaQueryWrapper<OrganizationDO> wrapper = Wrappers.lambdaQuery();
        // 最重要的数据权限条件：无论前端传什么筛选，组织范围只能落在自己的 ID 或省份集合内。
        if (!scope.global()) {
            wrapper.and(scoped -> {
                if (!scope.organizationIds().isEmpty()) {
                    scoped.in(OrganizationDO::getId, scope.organizationIds());
                }
                if (!scope.provinceCodes().isEmpty()) {
                    if (!scope.organizationIds().isEmpty()) {
                        scoped.or();
                    }
                    scoped.in(
                            OrganizationDO::getProvinceCode,
                            scope.provinceCodes().stream()
                                    .map(String::valueOf)
                                    .toList()
                    );
                }
            });
        }
        if (type != null) {
            wrapper.eq(OrganizationDO::getOrgType, type.name());
        }
        if (provinceCode != null) {
            wrapper.eq(OrganizationDO::getProvinceCode, provinceCode);
        }
        if (StringUtils.hasText(condition.getKeyword())) {
            String keyword = condition.getKeyword().trim();
            wrapper.and(nested -> nested
                    .like(OrganizationDO::getOrgCode, keyword)
                    .or()
                    .like(OrganizationDO::getOrgName, keyword));
        }
        wrapper.orderByAsc(OrganizationDO::getId);

        IPage<OrganizationDO> paged = organizationMapper.selectPage(
                new Page<>(page, size),
                wrapper
        );
        List<OrganizationItemVO> items = paged.getRecords().stream()
                .map(OrganizationItemVO::from)
                .toList();
        long total = paged.getTotal();
        return new OrganizationPageVO(
                items,
                total,
                page,
                size,
                (long) page * size < total
        );
    }

    /**
     * 新建组织主档（仅全局范围平台管理员，幂等）。
     * 输入编码（1～32）、名称（1～128）、类型、按类型要求的省份；默认新组织为启用、version=0。
     * 先规范化参数和指纹，再在幂等作用域下执行事务创建；编码查重 + 数据库唯一键双保险。
     */
    @Override
    public OrganizationCreatedVO createOrganization(
            OrganizationCreateRequest request,
            String idempotencyKey
    ) {
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        String orgCode = normalizeOrgCode(request.getOrgCode());
        String orgName = normalizeOrgName(request.getOrgName());
        OrganizationType type = parseOrganizationType(request.getOrgType());
        String provinceCode = normalizeProvinceForType(type, request.getProvinceCode(), true);
        String key = requireIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();
        requireGlobalScope();

        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("org_code", orgCode);
        fingerprint.put("org_name", orgName);
        fingerprint.put("org_type", type.name());
        fingerprint.put("province_code", provinceCode);

        return idempotencyService.execute(
                scopeOf(operatorId),
                OP_CREATE,
                key,
                fingerprint,
                IDEMPOTENCY_TTL,
                OrganizationCreatedVO.class,
                () -> doCreateOrganization(
                        orgCode,
                        orgName,
                        type,
                        provinceCode,
                        operatorId
                )
        );
    }

    /**
     * 查询单个组织详情。组织不存在与不在当前用户可见范围返回同一个 404，
     * 不向组织范围用户暴露其它组织的存在性。
     */
    @Override
    public OrganizationItemVO getOrganization(Long organizationId) {
        EffectiveScope scope = organizationScopeService.loadCurrentRequired();
        OrganizationDO organization = organizationId == null
                ? null
                : organizationMapper.selectById(organizationId);
        if (organization == null || !canAccessForOrganizationEndpoints(scope, organizationId)) {
            throw notFound("组织不存在或对当前用户不可见");
        }
        return OrganizationItemVO.from(organization);
    }

    /**
     * 修改组织名称、省份或启用状态（EP-089，仅全局范围平台管理员）。
     *
     * <p>输入至少包含一个可改字段 + 当前 version。province 与状态都按规则规范化；幂等键可选，
     * 提供时参与 24 小时幂等保护。即使调用者有 organization:update 功能权限，只要数据范围不是
     * global 也会被 DATA_FORBIDDEN 拒绝。</p>
     */
    @Override
    public IdVersionVO updateOrganization(
            Long organizationId,
            OrganizationUpdateRequest request,
            String idempotencyKey
    ) {
        if (organizationId == null) {
            throw invalidParam("organization_id 不能为空");
        }
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        if (request.getVersion() == null || request.getVersion() < 0) {
            throw invalidParam("version 必须为非负整数");
        }
        if (!request.hasOrgName() && !request.hasProvinceCode() && request.getStatus() == null) {
            throw invalidParam("org_name、province_code、status 至少提交一项");
        }
        String key = optionalIdempotencyKey(idempotencyKey);
        Long operatorId = currentUserProvider.requireUserId();
        EffectiveScope scope = organizationScopeService.loadCurrentRequired();
        OrganizationDO existing = requireOrganization(organizationId);
        // EP-089 的硬边界：global 功能角色和数据范围必须同时成立，组织管理员不能改自己组织。
        if (!scope.global()) {
            throw dataForbidden("仅平台管理员可修改组织");
        }

        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("organization_id", String.valueOf(organizationId));
        fingerprint.put("org_name_present", request.hasOrgName());
        fingerprint.put("org_name", request.hasOrgName() ? request.getOrgName() : null);
        fingerprint.put("province_code_present", request.hasProvinceCode());
        fingerprint.put("province_code", request.hasProvinceCode() ? request.getProvinceCode() : null);
        fingerprint.put("status", request.getStatus());
        fingerprint.put("version", request.getVersion());

        if (key == null) {
            return doUpdateOrganization(organizationId, request, operatorId);
        }
        return idempotencyService.execute(
                scopeOf(operatorId),
                OP_UPDATE,
                key,
                fingerprint,
                IDEMPOTENCY_TTL,
                IdVersionVO.class,
                () -> doUpdateOrganization(organizationId, request, operatorId)
        );
    }

    /**
     * 创建事务：先查编码是否重复，再插入启用状态的新行；数据库唯一键冲突也映射为
     * DUPLICATE_RELATION，避免并发下两个请求都通过预查。审计 after 快照与插入同事务。
     */
    private OrganizationCreatedVO doCreateOrganization(
            String orgCode,
            String orgName,
            OrganizationType type,
            String provinceCode,
            Long operatorId
    ) {
        // startedAt 仅用于审计记录耗时；业务结果以事务内写入为准。
        long startedAt = System.currentTimeMillis();
        OrganizationCreatedVO result = transactionTemplate.execute(status -> {
            long duplicates = organizationMapper.selectCount(
                    Wrappers.<OrganizationDO>lambdaQuery()
                            .eq(OrganizationDO::getOrgCode, orgCode)
            );
            if (duplicates > 0) {
                throw duplicateOrgCode();
            }

            LocalDateTime now = LocalDateTime.now();
            OrganizationDO entity = new OrganizationDO();
            entity.setOrgCode(orgCode);
            entity.setOrgName(orgName);
            entity.setOrgType(type.name());
            entity.setProvinceCode(provinceCode);
            entity.setStatus(ORGANIZATION_ACTIVE);
            entity.setCreatedAt(now);
            entity.setCreatedBy(operatorId);
            entity.setUpdatedAt(now);
            entity.setUpdatedBy(operatorId);
            entity.setDeleted(0);
            entity.setVersion(0);
            try {
                organizationMapper.insert(entity);
            } catch (DuplicateKeyException e) {
                throw duplicateOrgCode();
            }

            Map<String, Object> after = organizationSnapshot(entity);
            recordAudit(
                    operatorId,
                    OP_CREATE,
                    Map.of("after", after),
                    startedAt
            );
            return new OrganizationCreatedVO(
                    String.valueOf(entity.getId()),
                    entity.getOrgCode()
            );
        });
        if (result == null) {
            throw internalError("组织创建事务未返回结果");
        }
        return result;
    }

    /**
     * 修改事务：重新读取组织并核对请求 version；只更新请求显式提交的字段，未提交字段沿用旧值。
     * 更新前重新做名称/省份规则校验；带版本乐观锁写入并递增 version；审计保存完整 before/after，
     * 序列化或审计失败会抛出并回滚主表修改。
     */
    private IdVersionVO doUpdateOrganization(
            Long organizationId,
            OrganizationUpdateRequest request,
            Long operatorId
    ) {
        long startedAt = System.currentTimeMillis();
        IdVersionVO result = transactionTemplate.execute(status -> {
            OrganizationDO existing = requireOrganization(organizationId);
            if (!Objects.equals(existing.getVersion(), request.getVersion())) {
                throw versionConflict();
            }

            // 类型创建后不可改；省份是否允许为空由数据库中的现有类型决定。
            OrganizationType type = OrganizationType.from(existing.getOrgType())
                    .orElseThrow(() -> internalError("数据库中的组织类型非法"));
            String effectiveName = request.hasOrgName()
                    ? normalizeOrgName(request.getOrgName())
                    : existing.getOrgName();
            String effectiveProvince = request.hasProvinceCode()
                    ? normalizeProvinceForType(type, request.getProvinceCode(), false)
                    : existing.getProvinceCode();
            Integer effectiveStatus = request.getStatus() == null
                    ? existing.getStatus()
                    : normalizeStatus(request.getStatus());

            OrganizationDO update = new OrganizationDO();
            update.setId(organizationId);
            update.setOrgName(effectiveName);
            update.setProvinceCode(effectiveProvince);
            update.setStatus(effectiveStatus);
            update.setUpdatedAt(LocalDateTime.now());
            update.setUpdatedBy(operatorId);
            update.setVersion(request.getVersion());
            int rows = organizationMapper.updateById(update);
            if (rows != 1) {
                throw versionConflict();
            }

            int newVersion = request.getVersion() + 1;
            Map<String, Object> after = organizationSnapshot(existing);
            after.put("org_name", effectiveName);
            after.put("province_code", effectiveProvince);
            after.put("status", effectiveStatus);
            after.put("version", newVersion);
            recordAudit(
                    operatorId,
                    OP_UPDATE,
                    Map.of(
                            "before", organizationSnapshot(existing),
                            "after", after
                    ),
                    startedAt
            );
            return new IdVersionVO(String.valueOf(organizationId), newVersion);
        });
        if (result == null) {
            throw internalError("组织修改事务未返回结果");
        }
        return result;
    }

    /** 按主键读取组织主档，不存在统一 404。这里不负责范围判断，调用方按场景另行校验。 */
    private OrganizationDO requireOrganization(Long organizationId) {
        OrganizationDO organization = organizationId == null
                ? null
                : organizationMapper.selectById(organizationId);
        if (organization == null) {
            throw notFound("组织不存在或不可见");
        }
        return organization;
    }

    /** 详情可见范围：全局范围可看任意组织，组织范围只能看集合内 ID。 */
    private boolean canAccessForOrganizationEndpoints(
            EffectiveScope scope,
            Long organizationId
    ) {
        return scope.global() || scope.organizationIds().contains(organizationId);
    }

    /** 创建入口的硬性数据范围校验：必须 global，普通组织管理员即使有功能权限也不放行。 */
    private void requireGlobalScope() {
        if (!organizationScopeService.loadCurrentRequired().global()) {
            throw dataForbidden("仅平台管理员可创建组织");
        }
    }

    /** 组织编码去首尾空白后必须 1～32 字符；编码是业务唯一标识，保存后不可通过更新接口修改。 */
    private String normalizeOrgCode(String value) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > 32) {
            throw invalidParam("org_code 长度必须为 1-32");
        }
        return normalized;
    }

    /** 组织名称去首尾空白后必须 1～128 字符。 */
    private String normalizeOrgName(String value) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > 128) {
            throw invalidParam("org_name 长度必须为 1-128");
        }
        return normalized;
    }

    /** 只接受四种组织类型枚举；null/拼写错误直接参数非法。 */
    private OrganizationType parseOrganizationType(String value) {
        return OrganizationType.from(value)
                .orElseThrow(() -> invalidParam(
                        "org_type 只能是 SCHOOL、PROVINCE_ORGANIZER、NATIONAL_ORGANIZER、PLATFORM"
                ));
    }

    /**
     * 按组织类型强制省份规则：需要省份的类型不得为空，不需要的类型不得填写；
     * 非空省份必须命中启用的 CN_PROVINCE 字典项。创建与修改复用同一规则。
     */
    private String normalizeProvinceForType(
            OrganizationType type,
            String value,
            boolean creating
    ) {
        String provinceCode = normalizeProvinceCodeNullable(value);
        if (type.provinceRequired() && provinceCode == null) {
            throw invalidParam("学校或省级主办方必须填写 province_code");
        }
        if (!type.provinceRequired() && provinceCode != null) {
            throw invalidParam("国家级和平台组织不得填写 province_code");
        }
        if (provinceCode != null) {
            requireProvinceExists(provinceCode);
        } else if (creating && type.provinceRequired()) {
            throw invalidParam("province_code 不能为空");
        }
        return provinceCode;
    }

    private String normalizeProvinceCode(String value) {
        String provinceCode = normalizeProvinceCodeNullable(value);
        if (provinceCode == null) {
            throw invalidParam("province_code 不能为空");
        }
        return provinceCode;
    }

    private String normalizeProvinceCodeNullable(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    /** 通过字典查询服务校验省份编码，而不是直接读表或硬编码省份列表。 */
    private void requireProvinceExists(String provinceCode) {
        if (!dictionaryQueryService.containsEnabledValue(PROVINCE_DICTIONARY, provinceCode)) {
            throw invalidParam("province_code 不在启用的 CN_PROVINCE 字典中");
        }
    }

    /** 组织状态只允许 0（停用）或 1（启用）。 */
    private Integer normalizeStatus(Integer status) {
        if (!Objects.equals(ORGANIZATION_ACTIVE, status)
                && !Objects.equals(ORGANIZATION_DISABLED, status)) {
            throw invalidParam("status 只能是 0 或 1");
        }
        return status;
    }

    private String requireIdempotencyKey(String idempotencyKey) {
        if (!StringUtils.hasText(idempotencyKey)) {
            throw invalidParam("缺少 Idempotency-Key 请求头");
        }
        String key = idempotencyKey.trim();
        if (key.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
        return key;
    }

    private String optionalIdempotencyKey(String idempotencyKey) {
        if (!StringUtils.hasText(idempotencyKey)) {
            return null;
        }
        String key = idempotencyKey.trim();
        if (key.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
        return key;
    }

    private IdempotencyScope scopeOf(Long operatorId) {
        return new IdempotencyScope(
                IdempotencyScope.PrincipalType.USER,
                String.valueOf(operatorId)
        );
    }

    private Map<String, Object> organizationSnapshot(OrganizationDO organization) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("organization_id", organization.getId() == null
                ? null
                : String.valueOf(organization.getId()));
        snapshot.put("org_code", organization.getOrgCode());
        snapshot.put("org_name", organization.getOrgName());
        snapshot.put("org_type", organization.getOrgType());
        snapshot.put("province_code", organization.getProvinceCode());
        snapshot.put("status", organization.getStatus());
        snapshot.put("version", organization.getVersion());
        return snapshot;
    }

    /**
     * 写系统审计：操作人、模块 ORGANIZATION、动作、URI/方法/参数 JSON/远端地址/耗时。
     * 由事务内调用；若 JSON 序列化或审计写入失败，异常会回滚前面的业务修改。
     */
    private void recordAudit(
            Long operatorId,
            String operation,
            Map<String, Object> params,
            long startedAt
    ) {
        HttpServletRequest request = currentRequest();
        auditLogService.record(new AuditLogCommand(
                operatorId,
                "ORGANIZATION",
                operation,
                request == null ? null : request.getRequestURI(),
                request == null ? null : request.getMethod(),
                params(params),
                request == null ? null : request.getRemoteAddr(),
                Math.toIntExact(System.currentTimeMillis() - startedAt),
                0,
                null
        ));
    }

    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }

    /** 审计参数序列化为 JSON；失败不回退为空串，而是让整个事务失败，保证审计不丢。 */
    private String params(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw internalError("审计参数序列化失败");
        }
    }

    private BizException duplicateOrgCode() {
        return new BizException(
                ErrorCode.DUPLICATE_RELATION.getCode(),
                "组织编码已存在"
        );
    }

    private BizException versionConflict() {
        return new BizException(
                ErrorCode.BUSINESS_CONFLICT.getCode(),
                "组织已被他人修改，请刷新后重试"
        );
    }

    private BizException notFound(String message) {
        return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), message);
    }

    private BizException dataForbidden(String message) {
        return new BizException(ErrorCode.DATA_FORBIDDEN.getCode(), message);
    }

    private BizException invalidParam(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    private BizException internalError(String message) {
        return new BizException(ErrorCode.INTERNAL_ERROR.getCode(), message);
    }
}
