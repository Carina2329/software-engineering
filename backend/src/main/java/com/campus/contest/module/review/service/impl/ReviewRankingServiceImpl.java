package com.campus.contest.module.review.service.impl;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.review.mapper.ReviewRankingMapper;
import com.campus.contest.module.review.mapper.ReviewRankingRow;
import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.service.ReviewRankingExcelService;
import com.campus.contest.module.review.service.ReviewRankingService;
import com.campus.contest.module.review.vo.ReviewVos;
import com.campus.contest.module.team.support.model.RegistrationMemberSnapshot;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 评审成绩排名与 Excel 导出实现（对应接口 {@link ReviewRankingService}，EP-120 / EP-121）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：作品评审 → review 模块服务实现层。</li>
 *   <li>依赖的组件：
 *       <ul>
 *         <li>数据访问：{@link ReviewRankingMapper}（排名候选行与学校名称查询）、
 *             {@link ContestEditionMapper}（届次记录）；</li>
 *         <li>公共服务：{@link ContestAuthorizationService}（届次可管理校验）、
 *             {@link ContestAuditService}（导出审计）、{@link ReviewRankingExcelService}（Excel 生成）、
 *             {@link CurrentUserProvider}（当前导出人）、{@link ObjectMapper}（解析成员快照 JSON）、
 *             {@link TransactionTemplate}（导出流程编程式事务）、{@link Clock}（可注入时钟，便于测试“发布开放时间”）。</li>
 *       </ul>
 *   </li>
 *   <li>方法分组（按调用顺序）：
 *       <ol>
 *         <li>对外入口：{@link #ranking}（只读事务）、{@link #export}（编程式事务）；</li>
 *         <li>前置校验：{@link #managedOpenEdition} —— 届次存在、当前用户可管理、排名已开放；</li>
 *         <li>排名计算：{@link #rank} —— 查候选行、按作品分组、过滤“2~3 个已提交评审”的作品、算平均分、排序、按 top_n 截取；</li>
 *         <li>结果组装：{@link #toItems}、{@link #validateMembers}、{@link #loadSchoolNames}；</li>
 *         <li>参数与工具：{@link #parseTopN}（top_n 解析与 10000 上限）、{@link #auditParams}、
 *             异常构造 {@link #invalid}/{@link #conflict}/{@link #notFound}；</li>
 *         <li>内部载体：record {@link RankedEntry}（排名计算中间结果）、{@link ValidatedMembers}（校验后的成员名与学校）。</li>
 *       </ol>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>访问控制与开放条件</b>（{@link #managedOpenEdition}）：
 *       届次不存在 404；调用 ContestAuthorizationService.requireContestEventManageable 校验赛事管理范围；
 *       publish_start 为空或当前上海时区时间早于 publish_start 时返回 409“评审成绩排名尚未开放”。
 *       时间用可注入的 {@link Clock} 取，测试可通过固定时钟验证边界。</li>
 *   <li><b>排名口径</b>（{@link #rank}）：
 *       只纳入同时满足以下条件的作品：同一作品有 2~3 条评审指派且全部为“已完成”（assignment_status = 3）；
 *       每条评分 total_score 必须在 0~100 之间，且作品有提交时间。平均分 = 各评委总分之和 / 评委数，
 *       保留 2 位小数（HALF_UP）。排序规则：平均分降序 → 提交时间升序（同分先交者靠前）→ 作品 ID 升序。</li>
 *   <li><b>top_n</b>：保持 String 入参和既有解析口径——null、空串、纯空白返回 null（表示全部）；
 *       非空必须全为十进制数字且为正整数，并新增 1~10000 上限（MAX_TOP_N），超限返回 400 + 10001。</li>
 *   <li><b>结果最小披露</b>：条目只含名次、作品 ID、学校名、队伍名、成员姓名、平均分；
 *       成员姓名来自报名时冻结的 members_snapshot JSON，解析后校验队长在首位、姓名非空、学校存在，
 *       任何异常数据按 409 业务冲突处理而不是返回半截结果。</li>
 *   <li><b>事务设计（指标 12 重点）</b>：
 *       <ul>
 *         <li>{@code ranking()} 标注 {@code @Transactional(readOnly = true)}，只为只读查询提供一致性快照，不写库；</li>
 *         <li>{@code export()} 使用 {@link TransactionTemplate} 显式包事务：排名查询、Excel 生成、导出审计在同一事务内。
 *             取舍：把 Excel 生成放进事务会延长数据库连接持有时间，但能保证“审计写入失败则不出文件”，
 *             导出失败也不会留下成功审计；导出是低频管理动作，暂不拆异步任务。</li>
 *       </ul>
 *   </li>
 *   <li><b>导出审计</b>：成功导出写一条 REVIEW_RANKING_EXPORT 审计，记录届次 ID、top_n（全部时为空串）、导出条数与结果。</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
public class ReviewRankingServiceImpl implements ReviewRankingService {

    /** 业务时区：排名开放时间按北京时间比较。 */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /** top_n 上限：与 OpenAPI 说明保持一致，避免一次性拉取并生成过大的排名/导出结果 */
    private static final int MAX_TOP_N = 10000;
    /** 合法总分下界：0 分。 */
    private static final BigDecimal MIN_SCORE = BigDecimal.ZERO;
    /** 合法总分上界：100.00 分。 */
    private static final BigDecimal MAX_SCORE = new BigDecimal("100.00");
    /** 成员快照 JSON 的类型引用：List<RegistrationMemberSnapshot>。 */
    private static final TypeReference<List<RegistrationMemberSnapshot>> MEMBERS_TYPE =
            new TypeReference<>() {};
    /**
     * 排名排序规则：平均分降序 → 提交时间升序（同分先交者靠前）→ 作品 ID 升序（最终稳定的兜底键）。
     */
    private static final Comparator<RankedEntry> RANKING_ORDER = Comparator
            .comparing(RankedEntry::averageScore, Comparator.reverseOrder())
            .thenComparing(RankedEntry::submitTime)
            .thenComparing(RankedEntry::submissionId);

    /** 排名 Mapper：查询候选评分行与学校名称。 */
    private final ReviewRankingMapper rankingMapper;
    /** 届次 Mapper：读取届次名称、发布开放时间等。 */
    private final ContestEditionMapper editionMapper;
    /** 赛事管理授权服务：校验当前用户能否管理该届次。 */
    private final ContestAuthorizationService authorizationService;
    /** 赛事审计服务：写导出审计记录。 */
    private final ContestAuditService auditService;
    /** 当前登录用户提供者：导出时取操作人 ID。 */
    private final CurrentUserProvider currentUserProvider;
    /** Excel 生成服务：把排名条目写成 xlsx 字节。 */
    private final ReviewRankingExcelService excelService;
    /** JSON 解析器：解析报名成员快照。 */
    private final ObjectMapper objectMapper;
    /** 编程式事务模板：导出流程用它把排名查询、Excel 生成与审计包在同一个事务里。 */
    private final TransactionTemplate transactionTemplate;
    /** 可注入时钟：用于按上海时区判断是否已到 publish_start（测试可固定时间）。 */
    private final Clock clock;

    /**
     * EP-120 评审成绩排名预览（只读）。
     *
     * <p>实现：先解析 top_n（含上限校验）→ 校验届次存在/可管理/已开放
     * → 计算排名并返回视图。方法标注 @Transactional(readOnly = true)，保证只读路径使用只读事务。</p>
     */
    @Override
    @Transactional(readOnly = true) // 只读事务：排名查询不需要写库，使用只读语义
    public ReviewVos.ReviewRankingVO ranking(Long editionId, String topN) {
        // ① 解析 top_n：省略/空串/纯空白为 null（全部），非空须为 1~10000 的正整数
        Integer normalizedTopN = parseTopN(topN);
        // ② 校验届次存在、当前用户可管理、排名已开放
        ContestEditionDO edition = managedOpenEdition(editionId);
        // ③ 计算排名并返回视图（items + completedCount + exportCount）
        return rank(edition.getId(), normalizedTopN);
    }

    /**
     * EP-121 评审成绩排名 Excel 导出。
     *
     * <p>实现：解析 top_n → 取当前用户 → 在 TransactionTemplate 事务内：
     * 校验届次可管理且已开放 → 计算排名 → 无已完成作品时 409 → 生成 Excel → 写导出审计 → 返回文件。</p>
     */
    @Override
    public ReviewRankingExportFile export(Long editionId, String topN) {
        // ① 解析 top_n（与 ranking 完全同一口径）
        Integer normalizedTopN = parseTopN(topN);
        // ② 取当前登录用户 ID（导出审计需要记录操作人）
        Long userId = currentUserProvider.requireUserId();
        // 本流程用 TransactionTemplate 显式开启读写事务（既是只读查询，又要写导出审计）：排名查询、Excel 生成与导出审计在同一事务内。
        // 取舍：把 Excel 生成放在事务里会延长连接持有时间，但能保证“审计写入失败则不出文件”，
        // 且导出失败时不会留下成功审计记录；导出属于低频管理动作，暂不拆分异步任务。
        return transactionTemplate.execute(status -> {
            // ③ 校验届次存在、可管理、排名已开放
            ContestEditionDO edition = managedOpenEdition(editionId);
            // ④ 计算排名
            ReviewVos.ReviewRankingVO ranking = rank(edition.getId(), normalizedTopN);
            // ⑤ 没有任何已完成评审的作品 → 409“暂无可导出的评审成绩”
            if (ranking.completedCount() == 0) {
                throw conflict("暂无可导出的评审成绩");
            }
            // ⑥ 生成 Excel 文件（中文文件名 + xlsx 字节）
            ReviewRankingExportFile file = excelService.generate(
                    edition.getEditionName(), normalizedTopN, ranking.items());
            // ⑦ 写导出审计（成功后回执，若审计失败会抛异常导致事务回滚、不出文件）
            auditService.record(userId, "REVIEW_RANKING_EXPORT", auditParams(
                    edition.getId(), normalizedTopN, ranking.exportCount()));
            // ⑧ 返回文件
            return file;
        });
    }

    /**
     * 校验届次存在、当前用户可管理该赛事且排名已开放。
     *
     * @param editionId 届次 ID
     * @return 届次实体
     */
    private ContestEditionDO managedOpenEdition(Long editionId) {
        // 届次 ID 为空或查不到 → 404
        ContestEditionDO edition = editionId == null ? null : editionMapper.selectById(editionId);
        if (edition == null) {
            throw notFound("届次不存在");
        }
        // 校验当前用户是否具备该届次的赛事管理范围（无权限抛 DATA_FORBIDDEN）
        authorizationService.requireContestEventManageable(edition);
        // publish_start 为空表示从未设置开放发布 → 排名未开放
        if (edition.getPublishStart() == null) {
            throw conflict("评审成绩排名尚未开放");
        }
        // 以可注入时钟取上海时区当前时间，早于 publish_start 则未开放（409）
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        if (now.isBefore(edition.getPublishStart())) {
            throw conflict("评审成绩排名尚未开放");
        }
        return edition;
    }

    /**
     * 计算排名（纯内存计算，输入只有届次 ID 与限制条数）。
     *
     * <p>实现步骤：① 查候选评分行 → ② 按作品 ID 分组 → ③ 过滤“2~3 条指派且全部已完成”的作品，
     * 校验提交时间与总分范围并计算平均分 → ④ 按排序规则排序 → ⑤ 按 top_n 截取
     * → ⑥ 组装带学校名与成员姓名的条目。</p>
     */
    private ReviewVos.ReviewRankingVO rank(Long editionId, Integer normalizedTopN) {
        // ① 查询该届次所有候选评分行（SQL 内已过滤最新版本作品、已通过报名、已删除等条件）
        List<ReviewRankingRow> rows = rankingMapper.selectCandidates(editionId);
        // ② 按作品 ID 分组：同一作品的多条评审指派放在同一列表
        Map<Long, List<ReviewRankingRow>> grouped = new LinkedHashMap<>();
        for (ReviewRankingRow row : rows) {
            grouped.computeIfAbsent(row.submissionId(), ignored -> new ArrayList<>()).add(row);
        }

        // 存放通过筛选的作品排名中间结果
        List<RankedEntry> completed = new ArrayList<>();
        for (List<ReviewRankingRow> assignments : grouped.values()) {
            // ③ 规则 1：有效评审数必须是 2 或 3 个，否则视为评审未完成，不进入排名
            if (assignments.size() < 2 || assignments.size() > 3) {
                continue;
            }
            // ③ 规则 2：所有评审指派状态必须都是 3（已完成），否则整体跳过
            if (assignments.stream().anyMatch(
                    row -> !Integer.valueOf(3).equals(row.assignmentStatus()))) {
                continue;
            }
            ReviewRankingRow first = assignments.get(0);
            // ③ 已完成评审的作品必须存在提交时间，缺失说明数据异常 → 409
            if (first.submitTime() == null) {
                throw conflict("已完成评审作品缺少提交时间");
            }
            // ③ 累加各评委总分
            BigDecimal total = BigDecimal.ZERO;
            for (ReviewRankingRow row : assignments) {
                BigDecimal score = row.totalScore();
                // ③ 每条总分必须在 [0, 100] 内，否则数据异常 → 409
                if (score == null
                        || score.compareTo(MIN_SCORE) < 0
                        || score.compareTo(MAX_SCORE) > 0) {
                    throw conflict("已完成评审作品存在异常总分");
                }
                total = total.add(score);
            }
            // ③ 平均分 = 总分 / 评委数，保留 2 位小数（四舍五入 HALF_UP）
            BigDecimal average = total.divide(
                    BigDecimal.valueOf(assignments.size()), 2, RoundingMode.HALF_UP);
            // ③ 记录该作品的排名中间结果
            completed.add(new RankedEntry(
                    first.submissionId(),
                    first.teamName(),
                    first.membersSnapshot(),
                    first.submitTime(),
                    average
            ));
        }

        // ④ 按 平均分降序 → 提交时间升序 → 作品 ID 升序 排序
        completed.sort(RANKING_ORDER);
        // ⑤ 按 top_n 截取：null 表示全部；否则取前 min(topN, 总数) 条
        List<RankedEntry> selected = normalizedTopN == null
                ? List.copyOf(completed)
                : List.copyOf(completed.subList(0, Math.min(normalizedTopN, completed.size())));
        // ⑥ 组装对外条目（含学校名称与成员姓名）
        List<ReviewVos.ReviewRankingItemVO> items = toItems(selected);
        // 返回视图：completedCount 是全部已完成作品数，exportCount 是本次返回/导出的条数
        return new ReviewVos.ReviewRankingVO(items, completed.size(), items.size());
    }

    /**
     * 把排名中间结果转为对外条目：先批量校验成员快照并收集学校 ID，再批量查学校名，最后按名次组装。
     */
    private List<ReviewVos.ReviewRankingItemVO> toItems(List<RankedEntry> selected) {
        // 没有入选条目直接返回空列表
        if (selected.isEmpty()) {
            return List.of();
        }
        // 暂存每个条目的校验结果（成员姓名 + 学校 ID），同时收集去重后的学校 ID 集合
        List<ValidatedMembers> validated = new ArrayList<>(selected.size());
        Set<Long> schoolIds = new LinkedHashSet<>();
        for (RankedEntry entry : selected) {
            // 解析并校验该队伍的 members_snapshot
            ValidatedMembers members = validateMembers(entry.membersSnapshot());
            validated.add(members);
            schoolIds.add(members.schoolId());
        }
        // 一次性批量查询学校名称（避免 N+1 查询）
        Map<Long, String> schools = loadSchoolNames(schoolIds);
        List<ReviewVos.ReviewRankingItemVO> items = new ArrayList<>(selected.size());
        for (int index = 0; index < selected.size(); index++) {
            RankedEntry entry = selected.get(index);
            ValidatedMembers members = validated.get(index);
            String schoolName = schools.get(members.schoolId());
            // 学校不存在或名称为空 → 409，不输出不完整的排名
            if (schoolName == null || schoolName.isBlank()) {
                throw conflict("入选队伍学校不存在或名称不可用");
            }
            // 名次从 1 开始，平均分保留 2 位小数字符串
            items.add(new ReviewVos.ReviewRankingItemVO(
                    index + 1, // 名次：排序后的下标 + 1
                    String.valueOf(entry.submissionId()), // 作品 ID
                    schoolName, // 学校名（取自 organization.org_name）
                    entry.teamName(), // 队伍名
                    members.memberNames(), // 成员姓名列表
                    entry.averageScore().setScale(2, RoundingMode.HALF_UP).toPlainString() // 平均分字符串
            ));
        }
        return List.copyOf(items);
    }

    /**
     * 解析并校验报名成员快照 JSON。
     *
     * <p>校验规则：快照非空且可解析；成员列表非空；第一位必须是队长；每位成员姓名非空；
     * 队长必须有 schoolId。任一不满足都按 409 业务冲突处理。</p>
     */
    private ValidatedMembers validateMembers(String snapshot) {
        // 快照为空 → 409
        if (snapshot == null || snapshot.isBlank()) {
            throw conflict("入选队伍成员快照为空或无法解析");
        }
        List<RegistrationMemberSnapshot> members;
        try {
            // 把 JSON 快照反序列化为成员快照对象列表
            members = objectMapper.readValue(snapshot, MEMBERS_TYPE);
        } catch (Exception exception) {
            throw conflict("入选队伍成员快照无法解析");
        }
        // 成员列表为空 → 409
        if (members == null || members.isEmpty()) {
            throw conflict("入选队伍成员快照为空");
        }
        // 第一位成员必须是队长（报名冻结时约定队长排在最前）
        RegistrationMemberSnapshot leader = members.get(0);
        if (leader == null || !leader.leader()) {
            throw conflict("入选队伍成员快照第一位不是队长");
        }
        List<String> names = new ArrayList<>(members.size());
        // 逐个成员校验姓名非空并收集
        for (RegistrationMemberSnapshot member : members) {
            if (member == null || member.memberName() == null || member.memberName().isBlank()) {
                throw conflict("入选队伍成员姓名不能为空");
            }
            names.add(member.memberName());
        }
        // 队长的学校 ID 必须有值（排名展示需要）
        if (leader.schoolId() == null) {
            throw conflict("入选队伍成员快照缺少学校");
        }
        return new ValidatedMembers(List.copyOf(names), leader.schoolId());
    }

    /** 批量查询学校名称：schoolId -> orgName。 */
    private Map<Long, String> loadSchoolNames(Set<Long> schoolIds) {
        Map<Long, String> result = new HashMap<>();
        // 遍历查询结果写入映射
        for (var school : rankingMapper.selectSchools(schoolIds)) {
            result.put(school.schoolId(), school.orgName());
        }
        return result;
    }

    /** 组装导出审计参数：届次 ID、top_n（全部时为空串）、导出条数与结果标识。 */
    private Map<String, Object> auditParams(
            Long editionId, Integer normalizedTopN, long exportCount) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("edition_id", editionId);
        // top_n 为 null（全部）时用空串表示
        params.put("top_n", normalizedTopN == null ? "" : normalizedTopN);
        params.put("export_count", exportCount);
        params.put("result", "SUCCESS");
        return params;
    }

    /**
     * 解析 top_n 查询参数。
     *
     * <p>口径：null、空串、纯空白返回 null（表示返回全部）；非空时每个字符都必须是 ASCII 数字，
     * 解析为正整数且在 1~MAX_TOP_N（10000）之间；其余一律返回 400 + 10001。</p>
     */
    private Integer parseTopN(String raw) {
        // 省略参数 → 不限制条数
        if (raw == null) {
            return null;
        }
        // 去掉首尾空白（含全角空白）后为空 → 不限制条数
        String value = raw.strip();
        if (value.isEmpty()) {
            return null;
        }
        // 逐字符校验必须全为十进制数字，避免 "+5"、" 5"、"1e3"、负数或超长数字
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current < '0' || current > '9') {
                throw invalid("top_n 必须为正整数");
            }
        }
        try {
            // 转为整数
            int parsed = Integer.parseInt(value);
            // 必须为正整数（0 与负数不合法）
            if (parsed <= 0) {
                throw invalid("top_n 必须为正整数");
            }
            // 超过上限 10000 → 400 + 10001，提示具体上限
            if (parsed > MAX_TOP_N) {
                throw invalid("top_n 不能超过 " + MAX_TOP_N);
            }
            return parsed;
        } catch (NumberFormatException exception) {
            // 数字过长超出 int 范围同样按非正整数处理
            throw invalid("top_n 必须为正整数");
        }
    }

    /** 构造参数非法业务异常（400 + 10001）。 */
    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    /** 构造业务冲突异常（409 + 20001）。 */
    private BizException conflict(String message) {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), message);
    }

    /** 构造资源不存在异常（404）。 */
    private BizException notFound(String message) {
        return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), message);
    }

    /** 排名计算中间结果：作品 ID、队伍名、成员快照原文、提交时间、平均分。 */
    private record RankedEntry(
            Long submissionId,
            String teamName,
            String membersSnapshot,
            LocalDateTime submitTime,
            BigDecimal averageScore
    ) {
    }

    /** 成员快照校验结果：成员姓名列表 + 队长所属学校 ID。 */
    private record ValidatedMembers(List<String> memberNames, Long schoolId) {
    }
}