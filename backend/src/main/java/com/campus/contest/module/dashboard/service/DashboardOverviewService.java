package com.campus.contest.module.dashboard.service;

import com.campus.contest.module.dashboard.dto.DashboardDeadlineRow;
import com.campus.contest.module.dashboard.dto.DashboardLevelCountRow;
import com.campus.contest.module.dashboard.mapper.DashboardMapper;
import com.campus.contest.module.dashboard.vo.DashboardContestOperationsVO;
import com.campus.contest.module.dashboard.vo.DashboardDeadlineVO;
import com.campus.contest.module.dashboard.vo.DashboardLevelDistributionVO;
import com.campus.contest.module.dashboard.vo.DashboardOverviewVO;
import com.campus.contest.module.dashboard.vo.DashboardSummaryVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 数字大屏总览快照聚合服务。
 *
 * <p>把分散的统计查询组装成一次响应所需的完整总览结构：基础汇总指标、竞赛运营
 * 指标与级别分布、省份学校分布、用户角色分布、未来 7 天内即将截止的届次列表。
 * 整个服务使用只读事务，不写数据库。</p>
 *
 * <p>时间口径：数据库中的报名截止时间按 {@code Asia/Shanghai} 业务时区解释，
 * 统计“当前”与“未来 7 天”时使用同一时区的 {@link Clock} 当前时间，输出时间
 * 字段带明确偏移量。权限校验不放在 {@link #buildSnapshot()} 内，因为 WebSocket
 * 广播需要为所有连接复用同一份快照；HTTP 入口通过 {@link #getCurrentOverview()}
 * 先校验，WebSocket 则由处理器在连接建立与广播前逐连接复核。</p>
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DashboardOverviewService {

    /** 业务时区，用于把数据库本地时间和当前时间转换为带偏移量的输出时间。 */
    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /** 总览响应的数据来源说明文本。 */
    public static final String DATA_SOURCE = "平台组织、用户及竞赛届次业务库";
    /** 级别分布的固定输出顺序，保证前端图表顺序稳定。 */
    private static final List<String> LEVEL_ORDER = List.of("SCHOOL", "PROVINCE", "NATIONAL");
    /** 即将截止届次列表最多返回的条数。 */
    private static final int UPCOMING_DEADLINE_LIMIT = 5;

    private final DashboardMapper dashboardMapper;
    private final DashboardAccessService accessService;
    private final Clock clock;

    /**
     * 为当前登录用户查询总览快照。
     *
     * <p>先校验当前用户具备数字大屏功能权限和 GLOBAL 数据范围，再聚合快照；
     * 校验失败直接抛出业务异常，不执行统计查询。</p>
     */
    public DashboardOverviewVO getCurrentOverview() {
        // 先校验当前用户具备 dashboard:view 且数据范围为 GLOBAL，失败直接抛异常。
        accessService.requireCurrentAccess();
        // 校验通过后聚合并返回总览快照。
        return buildSnapshot();
    }

    /**
     * 聚合当前时刻的数字大屏总览快照。
     *
     * <p>步骤：以业务时区计算当前时间与输出时间戳 → 汇总基础指标 → 汇总竞赛运营
     * 指标与补齐后的级别分布 → 查询未来 7 天内（含当前时刻）即将截止的届次并
     * 转换为带偏移量的输出对象 → 查询省份学校与用户角色分布 → 组装总览响应。</p>
     *
     * <p>该方法本身不做权限校验，调用方必须保证已通过访问校验；内部使用同一个
     * {@code now} 参与届次报名截止判断和角色有效期判断，保证一次快照内时间口径一致。</p>
     */
    public DashboardOverviewVO buildSnapshot() {
        // 取当前时刻，供后续计算本地时间和输出时间戳。
        Instant nowInstant = clock.instant();
        // 数据库时间列按上海业务时区解释，因此把当前瞬间转换为该时区的本地时间参与 SQL 比较。
        LocalDateTime now = LocalDateTime.ofInstant(nowInstant, BUSINESS_ZONE);
        // 输出时间戳同样按业务时区表示并保留偏移量，精确到秒。
        OffsetDateTime generatedAt = nowInstant.atZone(BUSINESS_ZONE)
                // 转换为上海业务时区。
                .toOffsetDateTime()
                // 截断到秒，去掉毫秒/纳秒精度。
                .truncatedTo(ChronoUnit.SECONDS);

        // 组装基础汇总指标：有效学校数、活跃用户数、报名中届次数和待审核学校归属数。
        DashboardSummaryVO summary = new DashboardSummaryVO(
                // 统计有效学校数量（组织类型为 SCHOOL 且省份有效）。
                dashboardMapper.countEffectiveSchools(),
                // 统计启用且未删除的用户数量。
                dashboardMapper.countActiveUsers(),
                // 统计报名截止时间不早于当前时刻的启用届次数量。
                dashboardMapper.countRegisteringEditions(now),
                // 统计待审核的学校归属申请数量。
                dashboardMapper.countPendingAffiliations()
        );
        // 组装竞赛运营指标：竞赛系列数、已发布届次数和补齐后的级别分布。
        DashboardContestOperationsVO contestOperations = new DashboardContestOperationsVO(
                // 统计未删除的竞赛系列数量。
                dashboardMapper.countContestSeries(),
                // 统计未删除且非草稿状态的届次数量。
                dashboardMapper.countPublishedEditions(),
                // 查询各届次级别分组数量并按固定顺序补齐缺失级别。
                levelDistribution(dashboardMapper.selectLevelDistribution())
        );
        // 即将截止窗口为 [now, now + 7 天)，最多取 5 条。
        List<DashboardDeadlineVO> deadlines = dashboardMapper.selectUpcomingDeadlines(
                        // 查询窗口起点（含）：当前业务时区时间。
                        now,
                        // 查询窗口终点（不含）：当前时间往后 7 天。
                        now.plusDays(7),
                        // 最多返回 5 条即将截止的届次。
                        UPCOMING_DEADLINE_LIMIT
                ).stream()
                // 把数据库查询行转换为带业务时区偏移量的输出对象。
                .map(this::toDeadline)
                // 收集为不可变的输出列表。
                .toList();

        // 按响应结构组装完整总览快照并返回。
        return new DashboardOverviewVO(
                // 快照生成时间（带偏移量，精确到秒）。
                generatedAt,
                // 数据来源说明文本。
                DATA_SOURCE,
                // 基础汇总指标。
                summary,
                // 竞赛运营指标与级别分布。
                contestOperations,
                // 按省份统计有效学校数量及省份名称。
                dashboardMapper.selectProvinceSchools(),
                // 按角色统计当前有效分配的用户数量，有效期判断使用同一 now。
                dashboardMapper.selectUserRoles(now),
                // 未来 7 天内即将截止的届次列表。
                deadlines
        );
    }

    /**
     * 按固定级别顺序补齐级别分布。
     *
     * <p>数据库分组结果只包含有数据的级别；这里按 SCHOOL、PROVINCE、NATIONAL
     * 顺序输出，缺失级别数量补 0。若出现重复级别键，保留先出现的记录。</p>
     */
    private List<DashboardLevelDistributionVO> levelDistribution(List<DashboardLevelCountRow> rows) {
        // 把数据库分组结果转换为“级别 -> 统计行”的映射，便于按固定顺序取值。
        Map<String, DashboardLevelCountRow> byLevel = rows == null
                // 查询结果为 null 时用空映射兜底，避免后续空指针。
                ? Map.of()
                // 否则把结果行按级别收集为 Map。
                : rows.stream().collect(Collectors.toMap(
                        // 以级别作为 Map 的键。
                        DashboardLevelCountRow::level,
                        // 以原始统计行作为 Map 的值。
                        Function.identity(),
                        // 出现重复级别键时保留先出现的记录。
                        (left, right) -> left
                ));
        // 按固定级别顺序输出分布，缺失的级别数量补 0，保证前端图表顺序稳定。
        return LEVEL_ORDER.stream()
                // 为每个固定级别构造输出对象。
                .map(level -> new DashboardLevelDistributionVO(
                        // 级别编码，如 SCHOOL/PROVINCE/NATIONAL。
                        level,
                        // 映射中存在该级别则取实际数量，否则补 0。
                        byLevel.containsKey(level) ? byLevel.get(level).count() : 0
                ))
                // 收集为输出列表。
                .toList();
    }

    /**
     * 把即将截止届次的查询行转换为输出对象。
     *
     * <p>届次 ID 转为字符串输出；报名截止时间为数据库本地时间，这里按业务时区
     * 补充偏移量后再返回。</p>
     */
    private DashboardDeadlineVO toDeadline(DashboardDeadlineRow row) {
        // 把查询行映射为前端使用的即将截止届次对象。
        return new DashboardDeadlineVO(
                // 届次 ID 转为字符串，避免前端大整数精度丢失。
                String.valueOf(row.editionId()),
                // 届次名称。
                row.editionName(),
                // 所属竞赛系列名称。
                row.contestName(),
                // 届次级别编码。
                row.level(),
                // 报名截止时间按上海业务时区补充偏移量后输出。
                row.registerDeadline().atZone(BUSINESS_ZONE).toOffsetDateTime()
        );
    }
}
