package com.campus.contest.module.system.service.impl;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.module.organization.model.SchoolAffiliationState;
import com.campus.contest.module.organization.model.SchoolSelectionValidation;
import com.campus.contest.module.organization.service.SchoolAffiliationService;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.dto.ProfileUpdateRequest;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.system.service.AuditLogService;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.module.system.service.ProfileService;
import com.campus.contest.module.system.vo.CurrentUserVO;
import com.campus.contest.module.system.vo.IdVersionVO;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 个人档案实现（BIZ-PROFILE-001，对应接口 {@link ProfileService}）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：个人档案 → system 模块服务实现层。</li>
 *   <li>依赖的组件：
 *       <ul>
 *         <li>数据访问：{@link SysUserMapper}（sys_user，档案字段就存在用户表上，不另建档案表）；</li>
 *         <li>公共服务：{@link AuthorizationSnapshotService}（当前用户角色快照）、
 *             {@link SchoolAffiliationService}（学校归属状态与选校状态机）、
 *             {@link AuditLogService}（审计日志）、{@link IdempotencyService}（幂等执行）、
 *             {@link CurrentUserProvider}（当前用户）、{@link TransactionTemplate}（编程式事务）、
 *             {@link ObjectMapper}（审计参数序列化）。</li>
 *       </ul>
 *   </li>
 *   <li>方法分组：
 *       <ol>
 *         <li>EP-003 查询适配：{@link #applyProfileFields} → {@link #applySchoolFields}；</li>
 *         <li>EP-004 修改入口：{@link #updateMyProfile}（幂等 + 失败审计）→ {@link #requireIdempotencyKey}
 *             → {@link #doUpdateMyProfile}（参数校验、角色边界、选校校验、同校学号唯一预检、事务写库）；</li>
 *         <li>参数校验与字段边界：{@link #rejectUnexpectedFields}、{@link #collectChanges}、
 *             {@link #rejectRoleField}、{@link #putOwnField}；</li>
 *         <li>写库与审计：{@link #buildUpdateEntity}、{@link #schoolUpdateWrapper}、{@link #parseSchoolId}、
 *             {@link #recordSuccessAudit}、{@link #recordFailureAudit}、{@link #command}、
 *             {@link #requestedFieldNames}、{@link #beforeValues}、{@link #params}；</li>
 *         <li>角色判定与请求上下文：{@link #profileTypeOfUserType}、{@link #profileTypeOfRoles}、
 *             {@link #currentRequest}/{@link #requestUri}/{@link #requestMethod}/{@link #clientIp}；</li>
 *         <li>异常构造：{@link #invalidParam}/{@link #versionConflict}/{@link #duplicateStudentNo}。</li>
 *       </ol>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>只处理本人</b>：接口固定使用当前登录用户 ID，不接受目标用户 ID，水平越权没有入口。</li>
 *   <li><b>角色边界</b>：以 AuthorizationSnapshotService 的服务端角色快照为准，不信任前端输入。
 *       请求体通过 {@code presentFields} 区分“字段没提交”和“提交了空值”——只要请求体里出现过
 *       非本人角色的字段（如学生提交 title），哪怕值是空串或 null，也直接返回 400。</li>
 *   <li><b>乐观锁</b>：更新走 sys_user 上的 version 字段，WHERE version = ? 条件更新，
 *       影响行数不为 1 返回 HTTP 409 + 20001（BUSINESS_CONFLICT）。</li>
 *   <li><b>学号唯一</b>：学号按多组织基线 uk_sys_user_school_student(school_id, student_no)
 *       在同一学校内唯一；已选校学生按同校口径预检，尚未选校时退化为全平台口径保守校验，
 *       写库时再捕获唯一键冲突（DataIntegrityViolationException）兜底并发。</li>
 *   <li><b>选校</b>：调用公共 SchoolAffiliationService.validateSelection 判定状态机（首次选择 / 驳回后重申），
 *       持久化与审计由本服务在同一条 UPDATE、同一个事务内完成。学校与档案字段若同时提交，
 *       必须合并到同一条 UPDATE 里，避免“改了学校没改资料”或版本涨两次。</li>
 *   <li><b>事务（持久化事务的核心示例）</b>：写库与“成功审计”使用 {@link TransactionTemplate} 包在同一个事务内：
 *       任何一步失败（包括审计落库失败）都会整体回滚，保证“成功变更必须有审计”，
 *       不会出现“档案改成功但没有审计记录”的状态。</li>
 *   <li><b>幂等</b>：EP-004 的 Idempotency-Key 必填，缺失/空白/超长返回 400 + 10001；
 *       以「当前用户作用域 + 操作名 + 请求体指纹」交给幂等执行器，同用户同内容重放只生效一次。</li>
 *   <li><b>失败审计</b>：入口处捕获 BizException 后写一条 REJECTED 审计再原样抛出；
 *       失败审计自身写入失败只打告警，不会制造新的失败。</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProfileServiceImpl implements ProfileService {

    /** 姓名最大长度（与 ProfileUpdateRequest 的 @Size 上限一致）。 */
    private static final int REAL_NAME_MAX_LENGTH = 32;
    /** 学号最大长度。 */
    private static final int STUDENT_NO_MAX_LENGTH = 20;
    /** 学院最大长度。 */
    private static final int COLLEGE_MAX_LENGTH = 64;
    /** 专业最大长度。 */
    private static final int MAJOR_MAX_LENGTH = 64;
    /** 年级最大长度。 */
    private static final int GRADE_MAX_LENGTH = 8;
    /** 职称最大长度。 */
    private static final int TITLE_MAX_LENGTH = 32;

    /** 档案类型：学生。 */
    private static final String PROFILE_STUDENT = "STUDENT";
    /** 档案类型：教师。 */
    private static final String PROFILE_TEACHER = "TEACHER";
    /** 档案类型：其他（管理员/评委等，仅开放通用字段）。 */
    private static final String PROFILE_COMMON = "COMMON";

    /** 与 EP-003 user_type 的推导顺序保持一致，避免同一个账号在查询和修改时被判定成两种角色 */
    private static final List<String> TYPE_PRIORITY = List.of("ADMIN", "TEACHER", "REVIEWER", "STUDENT");

    /** 审计日志模块标识。 */
    private static final String MODULE = "PROFILE";
    /** 审计日志操作名：修改个人档案。 */
    private static final String OPERATION_UPDATE = "USER_PROFILE_UPDATE";
    /** 幂等结果缓存时长：24 小时。 */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);

    /** 字段名常量：姓名。 */
    private static final String FIELD_REAL_NAME = "real_name";
    /** 字段名常量：学号。 */
    private static final String FIELD_STUDENT_NO = "student_no";
    /** 字段名常量：学院。 */
    private static final String FIELD_COLLEGE = "college";
    /** 字段名常量：专业。 */
    private static final String FIELD_MAJOR = "major";
    /** 字段名常量：年级。 */
    private static final String FIELD_GRADE = "grade";
    /** 字段名常量：职称。 */
    private static final String FIELD_TITLE = "title";
    /** 字段名常量：学校 ID。 */
    private static final String FIELD_SCHOOL_ID = "school_id";
    /** 字段名常量：学校归属审核状态。 */
    private static final String FIELD_SCHOOL_STATUS = "school_verification_status";

    /** 学校归属状态：已通过学校管理员确认。 */
    private static final String SCHOOL_STATUS_VERIFIED = "VERIFIED";

    /** 用户表 Mapper：档案字段直接读写 sys_user。 */
    private final SysUserMapper userMapper;
    /** 授权快照服务：提供权威的服务端角色集合。 */
    private final AuthorizationSnapshotService authorizationSnapshotService;
    /** 当前登录用户提供者。 */
    private final CurrentUserProvider currentUserProvider;
    /** 编程式事务模板：把档案 UPDATE 与成功审计放进同一个事务。 */
    private final TransactionTemplate transactionTemplate;
    /** 审计日志服务。 */
    private final AuditLogService auditLogService;
    /** 幂等服务。 */
    private final IdempotencyService idempotencyService;
    /** JSON 序列化器。 */
    private final ObjectMapper objectMapper;
    /** 学校主档公共能力（BIZ-ORG-SCOPE-001）：只读状态与校验选校，持久化和审计仍由本服务负责 */
    private final SchoolAffiliationService schoolAffiliationService;

    // ------------------------------------------------------------------
    // EP-003 档案字段适配
    // ------------------------------------------------------------------

    /**
     * EP-003：在 UserAccessService 已组装好的 CurrentUserVO 上补齐个人档案字段。
     *
     * <p>实现步骤：① vo 为空直接返回 → ② 取当前用户并查 sys_user（不存在 404）
     * → ③ 按 user_type 推导档案类型 → ④ 写回最新 version 与学院
     * → ⑤ 按学生/教师/其他分别填充角色专属字段，其余角色字段显式置 null
     * → ⑥ 补齐学校归属字段。</p>
     */
    @Override
    public void applyProfileFields(CurrentUserVO vo) {
        // 防御：vo 为空时无事可做
        if (vo == null) {
            return;
        }
        // 取当前登录用户 ID 并查询 sys_user 最新记录
        Long userId = currentUserProvider.requireUserId();
        SysUserDO user = userMapper.selectById(userId);
        // 用户记录不存在 → 404
        if (user == null) {
            throw new BizException(
                    ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                    ErrorCode.RESOURCE_NOT_FOUND.getMessage()
            );
        }
        // 按 user_type 字符串推导档案类型（STUDENT / TEACHER / COMMON）
        String profileType = profileTypeOfUserType(vo.getUserType());
        // 回填档案乐观锁版本号，null 按 0 处理
        vo.setVersion(user.getVersion() == null ? 0 : user.getVersion());
        // 只返回当前角色可维护的字段，其余字段置空，避免教师页面拿学生字段、学生页面拿职称
        vo.setCollege(user.getCollege());
        if (PROFILE_STUDENT.equals(profileType)) {
            // 学生：返回学号、专业、年级，职称置空
            vo.setStudentNo(user.getStudentNo());
            vo.setMajor(user.getMajor());
            vo.setGrade(user.getGrade());
            vo.setTitle(null);
        } else {
            // 非学生：学号、专业、年级一律置空
            vo.setStudentNo(null);
            vo.setMajor(null);
            vo.setGrade(null);
            // 仅教师返回职称，其他角色（管理员/评委）职称也为空
            vo.setTitle(PROFILE_TEACHER.equals(profileType) ? user.getTitle() : null);
        }
        // 补齐学校归属相关字段
        applySchoolFields(vo, userId);
    }

    /**
     * 补齐 EP-003 的学校字段。
     *
     * <p>数据来源是公共 SchoolAffiliationService.getState，不直接读 organization 表，
     * 避免在个人档案模块复制学校主档与审核状态的判定逻辑。</p>
     *
     * <p>约定：school_id 为空表示“尚未选择学校”，此时状态一律返回 null，
     * 不能把数据库默认值 PENDING 当成“已提交待审核”展示。</p>
     */
    private void applySchoolFields(CurrentUserVO vo, Long userId) {
        // 从公共学校归属服务读取当前用户的学校归属状态
        SchoolAffiliationState state = schoolAffiliationService.getState(userId);
        // 未选校（状态为空或 schoolId 为空）：所有学校字段置空/false，状态置 null
        if (state == null || state.schoolId() == null) {
            vo.setSchoolId(null);
            vo.setSchoolName(null);
            vo.setProvinceCode(null);
            vo.setSchoolVerified(Boolean.FALSE);
            vo.setSchoolVerificationStatus(null);
            vo.setSchoolReviewReason(null);
            return;
        }
        // 已选校：回填学校 ID、名称、省份、审核状态、是否已验证、驳回原因
        vo.setSchoolId(String.valueOf(state.schoolId()));
        vo.setSchoolName(state.schoolName());
        vo.setProvinceCode(state.provinceCode());
        vo.setSchoolVerificationStatus(state.status());
        // 只有 VERIFIED 才算验证通过
        vo.setSchoolVerified(SCHOOL_STATUS_VERIFIED.equals(state.status()));
        vo.setSchoolReviewReason(state.reviewReason());
    }

    // ------------------------------------------------------------------
    // EP-004 修改本人档案
    // ------------------------------------------------------------------

    /**
     * EP-004：修改当前登录用户的个人档案（对外入口）。
     *
     * <p>实现步骤：① 取当前用户 ID 并记录开始时间（用于审计耗时）
     * → ② 校验 Idempotency-Key 必填（缺失/空白/超长 400 + 10001）
     * → ③ 交给幂等执行器，首次请求回调 doUpdateMyProfile
     * → ④ 若是 BizException（被拒绝的请求），写一条 REJECTED 审计后原样抛出。</p>
     */
    @Override
    public IdVersionVO updateMyProfile(ProfileUpdateRequest request, String idempotencyKey) {
        // ① 当前登录用户 ID 与请求开始时间
        Long userId = currentUserProvider.requireUserId();
        long startedAt = System.currentTimeMillis();
        try {
            // EP-004 契约中 Idempotency-Key 为必填：Controller 声明 required=false，由这里统一校验
            String key = requireIdempotencyKey(idempotencyKey);
            // ③ 幂等执行：用户作用域 + 操作名 + 请求体指纹；同内容重放直接返回缓存结果
            return idempotencyService.execute(
                    new IdempotencyScope(IdempotencyScope.PrincipalType.USER, String.valueOf(userId)),
                    OPERATION_UPDATE,
                    key,
                    request, // 请求体本身作为指纹参与幂等判定（ProfileUpdateRequest 未重写 equals 时按内容序列化）
                    IDEMPOTENCY_TTL,
                    IdVersionVO.class,
                    () -> doUpdateMyProfile(userId, request, startedAt)
            );
        } catch (BizException e) {
            // ④ 被拒绝的业务请求：记录失败审计（内部降级，不影响异常继续上抛）
            recordFailureAudit(userId, request, e, startedAt);
            throw e;
        }
    }

    /**
     * 校验并返回归一化后的幂等键：缺失、空白返回 400；trim 后超过 64 位返回 400。
     */
    private String requireIdempotencyKey(String idempotencyKey) {
        // 缺失或纯空白 → 400
        if (!StringUtils.hasText(idempotencyKey)) {
            throw invalidParam("Idempotency-Key 不能为空");
        }
        // 去首尾空白
        String key = idempotencyKey.trim();
        // 长度上限 64
        if (key.length() > 64) {
            throw invalidParam("Idempotency-Key 必须为 1-64 位非空字符串");
        }
        return key;
    }

    /**
     * 修改档案的真正业务逻辑（仅在幂等首次请求时执行）。
     *
     * <p>实现步骤：① 请求体/version 基础校验 → ② 读取用户当前记录
     * → ③ 读取服务端角色快照确定档案类型 → ④ 按角色收集并校验本次提交的字段（含角色越界判断）
     * → ⑤ 若提交了 school_id，调用公共学校归属服务校验选校状态机
     * → ⑥ 无实际变更时直接返回当前版本 → ⑦ 学号做同校唯一预检
     * → ⑧ 事务内执行单条 UPDATE（含 school 字段时为 UpdateWrapper）+ 成功审计
     * → ⑨ 返回新版本。</p>
     */
    private IdVersionVO doUpdateMyProfile(Long userId, ProfileUpdateRequest request, long startedAt) {
        // ① 请求体不能为空
        if (request == null) {
            throw invalidParam("请求体不能为空");
        }
        // ① 提交了白名单之外的字段（如 username/status/roles）→ 统一 400
        rejectUnexpectedFields(request);
        // ① 版本号必须存在且非负
        Integer version = request.getVersion();
        if (version == null || version < 0) {
            throw invalidParam("version 必须为非负整数");
        }

        // ② 读取用户当前记录（用于 before 快照、学号对比与学校对比）
        SysUserDO existing = userMapper.selectById(userId);
        if (existing == null) {
            throw new BizException(
                    ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                    ErrorCode.RESOURCE_NOT_FOUND.getMessage()
            );
        }

        // ③ 以服务端角色快照判定档案类型（不信任前端传入的 user_type）
        Set<String> roleCodes = authorizationSnapshotService.loadRequired(userId).roleCodes();
        String profileType = profileTypeOfRoles(roleCodes);

        // ④ 按角色收集本次真正提交的字段：未出现的字段不进 changes，保持原值
        Map<String, String> changes = collectChanges(request, profileType);

        // ⑤ 选校：交给公共 SchoolAffiliationService 判定状态机，本服务不重复实现审核规则
        SchoolSelectionValidation schoolSelection = null;
        if (request.hasField(FIELD_SCHOOL_ID)) {
            // school_id 在契约里是字符串，解析并校验为正整数
            Long schoolId = parseSchoolId(request.getSchoolId());
            // 由公共学校归属服务校验：能否选这所学校、目标审核状态是什么
            schoolSelection = schoolAffiliationService.validateSelection(userId, schoolId, version);
            // 只有学校真的发生变化才写入 changes（noChange 时忽略）
            if (!schoolSelection.noChange()) {
                changes.put(FIELD_SCHOOL_ID, String.valueOf(schoolId));
                changes.put(FIELD_SCHOOL_STATUS, schoolSelection.targetStatus());
            }
        }
        // ⑥ 没有任何字段需要变更
        if (changes.isEmpty()) {
            if (schoolSelection != null) {
                // 提交的学校与当前状态一致：不写库、不涨版本、不写审计，直接返回当前版本
                return new IdVersionVO(String.valueOf(userId), version);
            }
            // 既没改档案也没改学校 → 400（至少提交一个档案字段）
            throw invalidParam("至少提交一个档案字段");
        }

        // ⑦ 学号唯一预检：只有提交了新学号且与库内不同才检查
        String newStudentNo = changes.get(FIELD_STUDENT_NO);
        if (newStudentNo != null && !Objects.equals(newStudentNo, existing.getStudentNo())) {
            // 同校学号唯一：以本次请求生效后的学校为准；尚未选校时退化为全平台口径保守校验
            Long compareSchoolId = changes.containsKey(FIELD_SCHOOL_ID)
                    ? Long.valueOf(changes.get(FIELD_SCHOOL_ID))
                    : existing.getSchoolId();
            // 没有学校（尚未选校）→ 全平台范围内查重；有学校 → 同校内查重（排除本人）
            long conflicts = compareSchoolId == null
                    ? userMapper.countByStudentNoExcluding(newStudentNo, userId)
                    : userMapper.countByStudentNoInSchoolExcluding(newStudentNo, compareSchoolId, userId);
            if (conflicts > 0) {
                throw duplicateStudentNo();
            }
        }

        // 是否同时修改了学校：决定走 UpdateWrapper（需要把学校审核字段显式清空）还是普通实体更新
        boolean schoolChanged = changes.containsKey(FIELD_SCHOOL_ID);
        // ⑧ 事务内完成“更新档案 + 写成功审计”，两者同成同败
        Integer newVersion = transactionTemplate.execute(status -> {
            int rows;
            try {
                // 学校与档案字段必须在同一条 UPDATE 中生效，避免出现“改了学校没改资料”或版本涨两次
                rows = schoolChanged
                        ? userMapper.update(null, schoolUpdateWrapper(userId, version, changes))
                        : userMapper.updateById(buildUpdateEntity(userId, version, changes));
            } catch (DataIntegrityViolationException e) {
                // 并发写入同一学号时，唯一索引是最后一道防线；这里转成明确业务错误而不是 500
                if (changes.containsKey(FIELD_STUDENT_NO)) {
                    throw duplicateStudentNo();
                }
                throw e;
            }
            // 影响行数不为 1 → 版本已变化（乐观锁冲突），抛 409 回滚事务
            if (rows != 1) {
                throw versionConflict();
            }
            // “成功变更必须有审计”：审计写入放在同一事务内。
            // 审计落库失败会抛出运行时异常，事务整体回滚，档案不会出现“改成功但没有审计”的状态。
            recordSuccessAudit(userId, existing, changes, version, version + 1, startedAt);
            // 返回更新后的版本号
            return version + 1;
        });
        // 防御性检查：事务未返回结果按系统错误处理
        if (newVersion == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "档案更新事务未返回结果");
        }

        // ⑨ 返回用户 ID 与新版本号
        return new IdVersionVO(String.valueOf(userId), newVersion);
    }

    // ------------------------------------------------------------------
    // 参数校验与字段边界
    // ------------------------------------------------------------------

    /** 拒绝请求体中出现过的白名单外字段（如 username、status、roles、password 等）。 */
    private void rejectUnexpectedFields(ProfileUpdateRequest request) {
        // 取出 DTO 通过 @JsonAnySetter 收集到的越界字段名
        List<String> unexpected = request.getUnexpectedFields();
        // 存在越界字段 → 400，并列出具体字段名
        if (unexpected != null && !unexpected.isEmpty()) {
            throw invalidParam("不允许通过个人档案接口修改字段：" + String.join("、", unexpected));
        }
    }

    /**
     * 按角色收集本次真正提交的字段，并在收集过程中完成角色边界和长度校验。
     * 只有出现在请求体中的字段才会进入结果，未出现的字段保持库内原值。
     */
    private Map<String, String> collectChanges(ProfileUpdateRequest request, String profileType) {
        // 有序 Map：记录字段名 -> 归一化后的新值
        Map<String, String> changes = new LinkedHashMap<>();

        // 姓名、学院对所有角色开放
        putOwnField(changes, request, FIELD_REAL_NAME, request.getRealName(), REAL_NAME_MAX_LENGTH, "姓名");
        putOwnField(changes, request, FIELD_COLLEGE, request.getCollege(), COLLEGE_MAX_LENGTH, "学院");

        if (PROFILE_STUDENT.equals(profileType)) {
            // 学生：拒绝职称字段（哪怕提交空值也算越界），接受学号/专业/年级
            rejectRoleField(request, FIELD_TITLE, "学生档案不允许修改职称");
            putOwnField(changes, request, FIELD_STUDENT_NO, request.getStudentNo(), STUDENT_NO_MAX_LENGTH, "学号");
            putOwnField(changes, request, FIELD_MAJOR, request.getMajor(), MAJOR_MAX_LENGTH, "专业");
            putOwnField(changes, request, FIELD_GRADE, request.getGrade(), GRADE_MAX_LENGTH, "年级");
        } else if (PROFILE_TEACHER.equals(profileType)) {
            // 教师：拒绝学生专属字段，接受职称
            rejectRoleField(request, FIELD_STUDENT_NO, "教师档案不允许修改学号");
            rejectRoleField(request, FIELD_MAJOR, "教师档案不允许修改专业");
            rejectRoleField(request, FIELD_GRADE, "教师档案不允许修改年级");
            putOwnField(changes, request, FIELD_TITLE, request.getTitle(), TITLE_MAX_LENGTH, "职称");
        } else {
            // 其他角色（管理员/评委等）：四个学生/教师专属字段全部拒绝，只保留通用字段
            rejectRoleField(request, FIELD_STUDENT_NO, "当前角色不允许修改学号");
            rejectRoleField(request, FIELD_MAJOR, "当前角色不允许修改专业");
            rejectRoleField(request, FIELD_GRADE, "当前角色不允许修改年级");
            rejectRoleField(request, FIELD_TITLE, "当前角色不允许修改职称");
        }
        return changes;
    }

    /**
     * 角色越界：只要请求体里“出现过”非本人角色的字段就返回参数错误，
     * 哪怕值是空串或 null。仅按“值非空”判断会让 {"title":""} 静默通过，等于绕过角色边界。
     */
    private void rejectRoleField(ProfileUpdateRequest request, String field, String message) {
        // 只要字段出现在请求体里（hasField 基于 presentFields，而非值是否非空）就拒绝
        if (request.hasField(field)) {
            throw invalidParam(message);
        }
    }

    /**
     * 只处理请求体里确实出现过的“本人角色字段”。
     * 出现但值为 null / 空串时返回 400，而不是静默忽略。
     */
    private void putOwnField(
            Map<String, String> changes,
            ProfileUpdateRequest request,
            String field,
            String rawValue,
            int maxLength,
            String label
    ) {
        // 字段没有出现在请求体里 → 不处理（保持库内原值）
        if (!request.hasField(field)) {
            return;
        }
        // 字段出现了但值为 null → 400
        if (rawValue == null) {
            throw invalidParam(label + "不能为空");
        }
        // 去首尾空白
        String value = rawValue.trim();
        // 去空白后为空 → 400
        if (value.isEmpty()) {
            throw invalidParam(label + "不能为空");
        }
        // 超过最大长度 → 400（与 DTO 的 @Size 保持一致的双重校验）
        if (value.length() > maxLength) {
            throw invalidParam(label + "长度不能超过 " + maxLength + " 个字符");
        }
        // 学号额外禁止包含空白字符
        if (FIELD_STUDENT_NO.equals(field) && value.chars().anyMatch(Character::isWhitespace)) {
            throw invalidParam("学号不能包含空格");
        }
        // 记录归一化后的新值
        changes.put(field, value);
    }

    // ------------------------------------------------------------------
    // 写库与审计
    // ------------------------------------------------------------------

    /**
     * 构造普通档案字段更新实体（不涉及学校变更时使用）。
     *
     * <p>只设置 changes 中出现过的字段与主键/version/审计字段，MyBatis-Plus 的 updateById
     * 会跳过 null 字段，因此未提交的字段不会被动到；version 作为乐观锁条件参与 WHERE。</p>
     */
    private SysUserDO buildUpdateEntity(Long userId, Integer version, Map<String, String> changes) {
        SysUserDO update = new SysUserDO();
        update.setId(userId);
        update.setVersion(version); // 乐观锁条件：WHERE id = ? AND version = ?
        update.setUpdatedAt(LocalDateTime.now());
        update.setUpdatedBy(userId);
        // 仅当 changes 中出现该字段时才写入新值
        if (changes.containsKey(FIELD_REAL_NAME)) {
            update.setRealName(changes.get(FIELD_REAL_NAME));
        }
        if (changes.containsKey(FIELD_STUDENT_NO)) {
            update.setStudentNo(changes.get(FIELD_STUDENT_NO));
        }
        if (changes.containsKey(FIELD_COLLEGE)) {
            update.setCollege(changes.get(FIELD_COLLEGE));
        }
        if (changes.containsKey(FIELD_MAJOR)) {
            update.setMajor(changes.get(FIELD_MAJOR));
        }
        if (changes.containsKey(FIELD_GRADE)) {
            update.setGrade(changes.get(FIELD_GRADE));
        }
        if (changes.containsKey(FIELD_TITLE)) {
            update.setTitle(changes.get(FIELD_TITLE));
        }
        return update;
    }

    /**
     * 学校与档案字段的单条 UPDATE。
     *
     * <p>用 UpdateWrapper 而不是 {@link #buildUpdateEntity} 的原因：
     * 选校成功要把 school_reviewed_by / school_reviewed_at / school_review_reason 显式清空，
     * 而 MyBatis-Plus 的 updateById 默认忽略 null 字段，清不掉上一次的驳回原因。
     * 版本号在这里手工 +1，并用 where version = ? 保证与乐观锁语义一致。</p>
     *
     * <p>这里刻意使用字符串列名（而不是 Lambda 列缓存）：Lambda 写法依赖 MyBatis-Plus
     * 在运行期缓存的 entity 字段元数据，脱离 MyBatis 初始化（例如纯 Mockito 单测）
     * 会抛 "can not find lambda cache for this entity"，使这条最关键的分支无法被单测覆盖。</p>
     */
    private UpdateWrapper<SysUserDO> schoolUpdateWrapper(
            Long userId,
            Integer version,
            Map<String, String> changes
    ) {
        UpdateWrapper<SysUserDO> wrapper = Wrappers.update();
        // WHERE 条件：主键 + 乐观锁版本 + 未逻辑删除
        wrapper.eq("id", userId)
                .eq("version", version)
                .eq("deleted", 0);
        // 按 changes 中出现的档案字段逐个 SET
        if (changes.containsKey(FIELD_REAL_NAME)) {
            wrapper.set("real_name", changes.get(FIELD_REAL_NAME));
        }
        if (changes.containsKey(FIELD_STUDENT_NO)) {
            wrapper.set("student_no", changes.get(FIELD_STUDENT_NO));
        }
        if (changes.containsKey(FIELD_COLLEGE)) {
            wrapper.set("college", changes.get(FIELD_COLLEGE));
        }
        if (changes.containsKey(FIELD_MAJOR)) {
            wrapper.set("major", changes.get(FIELD_MAJOR));
        }
        if (changes.containsKey(FIELD_GRADE)) {
            wrapper.set("grade", changes.get(FIELD_GRADE));
        }
        if (changes.containsKey(FIELD_TITLE)) {
            wrapper.set("title", changes.get(FIELD_TITLE));
        }
        // 学校字段：写入新学校、新审核状态，并显式把上次审核信息清空（UpdateWrapper 可 SET NULL）
        wrapper.set("school_id", Long.valueOf(changes.get(FIELD_SCHOOL_ID)))
                .set("school_verification_status", changes.get(FIELD_SCHOOL_STATUS))
                .set("school_reviewed_by", null)
                .set("school_reviewed_at", null)
                .set("school_review_reason", null)
                // 审计字段与版本号加一
                .set("updated_at", LocalDateTime.now())
                .set("updated_by", userId)
                .set("version", version + 1);
        return wrapper;
    }

    /** school_id 在契约里是字符串，落库是 BIGINT organization.id */
    private Long parseSchoolId(String rawValue) {
        // 不能为空
        if (!StringUtils.hasText(rawValue)) {
            throw invalidParam("学校不能为空");
        }
        String value = rawValue.trim();
        long schoolId;
        try {
            // 必须能被解析为数字
            schoolId = Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw invalidParam("学校 ID 必须为数字");
        }
        // 必须是正整数
        if (schoolId <= 0) {
            throw invalidParam("学校 ID 必须为正整数");
        }
        return schoolId;
    }

    /**
     * 成功变更的审计：由事务内调用，写入失败直接抛出，让档案更新一起回滚。
     * 这是“成功变更必须有审计”的实现方式，不做静默降级。
     */
    private void recordSuccessAudit(
            Long userId,
            SysUserDO before,
            Map<String, String> changes,
            Integer versionBefore,
            Integer versionAfter,
            long startedAt
    ) {
        // 组装审计参数：变更字段列表、修改前后值、版本变化与结果标识
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("changed_fields", new ArrayList<>(changes.keySet()));
        params.put("before", beforeValues(before, changes.keySet()));
        params.put("after", new LinkedHashMap<>(changes));
        params.put("version_before", versionBefore);
        params.put("version_after", versionAfter);
        params.put("result", "SUCCESS");
        // 写入审计日志（失败会抛出异常并触发事务回滚）
        auditLogService.record(command(userId, params, 0, startedAt));
    }

    /**
     * 被拒绝请求的审计：本身已经失败，不能因为审计再制造新的失败，
     * 因此这里做有限降级（记录告警），不影响返回给调用方的业务错误。
     */
    private void recordFailureAudit(Long userId, ProfileUpdateRequest request, BizException failure, long startedAt) {
        // 组装失败审计参数：请求中出现过的字段名、结果标识与失败原因
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("changed_fields", requestedFieldNames(request));
        params.put("result", "REJECTED");
        params.put("reason", failure.getMessage());
        try {
            // 写入失败审计，结果码使用业务异常的错误码
            auditLogService.record(command(userId, params, failure.getCode(), startedAt));
        } catch (RuntimeException e) {
            // 失败审计自身写入异常只打告警，不掩盖原始业务异常
            log.warn("个人档案拒绝记录审计写入失败: operation={}, error={}",
                    OPERATION_UPDATE, e.getClass().getSimpleName());
        }
    }

    /** 构造审计命令：补充模块、操作名、请求 URI/Method、参数 JSON、客户端 IP 与耗时。 */
    private AuditLogCommand command(Long userId, Map<String, Object> params, Integer result, long startedAt) {
        return new AuditLogCommand(
                userId, // 操作人 = 当前用户本人
                MODULE, // 模块：PROFILE
                OPERATION_UPDATE, // 操作名：USER_PROFILE_UPDATE
                requestUri(), // 当前请求 URI
                requestMethod(), // 当前请求方法
                params(params), // 参数序列化为 JSON
                clientIp(), // 客户端 IP
                // 耗时毫秒：当前时间 - 开始时间，并防止超过 int 上界
                Math.toIntExact(Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - startedAt)),
                result == null ? 0 : result, // 结果码
                null // 扩展保留字段
        );
    }

    /** 取出请求体中出现过的字段名集合（空串 / null 也算提交过），用于失败审计。 */
    private List<String> requestedFieldNames(ProfileUpdateRequest request) {
        // 请求体为空时返回空列表
        if (request == null) {
            return new ArrayList<>();
        }
        // 按“请求体里出现过的字段”统计，空串 / null 也算提交过
        return new ArrayList<>(request.getPresentFields());
    }

    /** 按变更字段集合从用户实体中取修改前值，组装审计 before 快照。 */
    private Map<String, Object> beforeValues(SysUserDO user, Set<String> fields) {
        Map<String, Object> before = new LinkedHashMap<>();
        // 只记录本次变更涉及的字段，白名单之外的字段不会进入审计
        for (String field : fields) {
            switch (field) {
                case FIELD_REAL_NAME -> before.put(field, user.getRealName());
                case FIELD_STUDENT_NO -> before.put(field, user.getStudentNo());
                case FIELD_COLLEGE -> before.put(field, user.getCollege());
                case FIELD_MAJOR -> before.put(field, user.getMajor());
                case FIELD_GRADE -> before.put(field, user.getGrade());
                case FIELD_TITLE -> before.put(field, user.getTitle());
                case FIELD_SCHOOL_ID -> before.put(field, user.getSchoolId() == null
                        ? null
                        : String.valueOf(user.getSchoolId()));
                case FIELD_SCHOOL_STATUS -> before.put(field, user.getSchoolVerificationStatus());
                default -> {
                    // 白名单外的字段不会进入审计
                }
            }
        }
        return before;
    }

    /** 把审计参数序列化成 JSON；失败时降级返回 "{}" 并打告警。 */
    private String params(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            log.warn("个人档案审计参数序列化失败: {}", e.getClass().getSimpleName());
            return "{}";
        }
    }

    // ------------------------------------------------------------------
    // 角色判定与请求上下文
    // ------------------------------------------------------------------

    /** 把 EP-003 的 user_type 字符串映射为档案类型：STUDENT / TEACHER / COMMON（忽略大小写）。 */
    private String profileTypeOfUserType(String userType) {
        // 学生类型
        if (PROFILE_STUDENT.equalsIgnoreCase(userType == null ? "" : userType.trim())) {
            return PROFILE_STUDENT;
        }
        // 教师类型
        if (PROFILE_TEACHER.equalsIgnoreCase(userType == null ? "" : userType.trim())) {
            return PROFILE_TEACHER;
        }
        // 其他角色统一按 COMMON 处理
        return PROFILE_COMMON;
    }

    /** 复用 EP-003 的角色优先级：ADMIN > TEACHER > REVIEWER > STUDENT */
    private String profileTypeOfRoles(Set<String> roleCodes) {
        // 没有任何角色 → COMMON
        if (roleCodes == null || roleCodes.isEmpty()) {
            return PROFILE_COMMON;
        }
        // 按优先级找第一个命中的角色；只有 TEACHER / STUDENT 会映射到对应档案类型，其余为 COMMON
        for (String candidate : TYPE_PRIORITY) {
            if (roleCodes.contains(candidate)) {
                return switch (candidate) {
                    case "TEACHER" -> PROFILE_TEACHER;
                    case "STUDENT" -> PROFILE_STUDENT;
                    default -> PROFILE_COMMON;
                };
            }
        }
        // 不包含优先级列表中的任何角色 → COMMON
        return PROFILE_COMMON;
    }

    /** 取当前线程的 HttpServletRequest；非 Web 上下文返回 null。 */
    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }

    /** 当前请求 URI，非 Web 上下文返回 null。 */
    private String requestUri() {
        HttpServletRequest request = currentRequest();
        return request == null ? null : request.getRequestURI();
    }

    /** 当前请求 HTTP 方法，非 Web 上下文返回 null。 */
    private String requestMethod() {
        HttpServletRequest request = currentRequest();
        return request == null ? null : request.getMethod();
    }

    /** 当前请求客户端 IP，非 Web 上下文返回 null（取 remoteAddr，与项目其他审计口径一致）。 */
    private String clientIp() {
        HttpServletRequest request = currentRequest();
        return request == null ? null : request.getRemoteAddr();
    }

    // ------------------------------------------------------------------
    // 业务异常
    // ------------------------------------------------------------------

    /** 构造参数非法业务异常（400）。 */
    private BizException invalidParam(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    /** 构造乐观锁版本冲突业务异常（409）。 */
    private BizException versionConflict() {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), "资料已被修改，请刷新后重试");
    }

    /** 构造学号重复业务异常（409）。 */
    private BizException duplicateStudentNo() {
        return new BizException(ErrorCode.DUPLICATE_RELATION.getCode(), "学号已存在，请使用本人唯一学号");
    }
}