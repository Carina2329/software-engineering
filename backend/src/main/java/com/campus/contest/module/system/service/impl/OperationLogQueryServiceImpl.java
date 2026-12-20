package com.campus.contest.module.system.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.log.LogSanitizer;
import com.campus.contest.module.organization.model.EffectiveScope;
import com.campus.contest.module.organization.service.OrganizationScopeService;
import com.campus.contest.module.system.dto.OperationLogPageQuery;
import com.campus.contest.module.system.entity.SysOperLogDO;
import com.campus.contest.module.system.mapper.SysOperLogMapper;
import com.campus.contest.module.system.service.OperationLogQueryService;
import com.campus.contest.module.system.vo.OperationLogDetailVO;
import com.campus.contest.module.system.vo.OperationLogItemVO;
import com.campus.contest.module.system.vo.OperationLogPageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 操作日志查询服务实现。
 *
 * <p>该类同时承担“安全边界”和“查询规范化”两类职责：</p>
 * <ul>
 *   <li>权限：只允许平台 GLOBAL 管理员查看全平台日志；</li>
 *   <li>输入：限制页码、每页数量、字段长度、结果码、时间跨度和排序字段；</li>
 *   <li>时间：数据库按上海业务时区保存 LocalDateTime，查询条件把 OffsetDateTime 转成
 *       {@code [from, to)} 半开区间，避免结束时刻重复包含；</li>
 *   <li>输出：统一把结果码 0 映射为 SUCCESS，并在详情读取时再次执行日志脱敏。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class OperationLogQueryServiceImpl implements OperationLogQueryService {

    /** 数据库业务时间统一按 Asia/Shanghai 解释和展示。 */
    static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /** 未传时间范围时的默认查询窗口。 */
    private static final Duration DEFAULT_RANGE = Duration.ofDays(30);
    /** 单次查询允许的最大时间窗口，避免全表扫描拖垮审计库。 */
    private static final Duration MAX_RANGE = Duration.ofDays(90);
    /** 默认分页大小与上限。 */
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    /** 结果码上限，与接口契约的 1～999999 保持一致。 */
    private static final int MAX_RESULT_CODE = 999_999;
    /** 只允许四个有索引或稳定语义的排序字段，禁止把任意字符串拼入 SQL。 */
    private static final Set<String> SORT_FIELDS = Set.of(
            "created_at",
            "duration_ms",
            "result",
            "id"
    );

    private final SysOperLogMapper operLogMapper;
    private final OrganizationScopeService organizationScopeService;
    private final LogSanitizer logSanitizer;
    private final Clock clock;

    /**
     * 平台全局管理员分页查询。
     *
     * <p>查询条件先全部解析和校验，确认不合法时在访问数据库前失败；随后使用 MyBatis-Plus
     * 参数化 Lambda 条件拼装 SQL，排序字段仍经白名单再次校验。默认时间区间为当前时间向前 30 天，
     * 固定使用左闭右开，保证边界时刻只命中一次。</p>
     */
    @Override
    @Transactional(readOnly = true)
    public OperationLogPageVO page(OperationLogPageQuery query) {
        requirePlatformGlobalAdmin();
        int pageNo = pageNumber(query);
        int pageSize = pageSize(query);
        Long userId = validateUserId(query == null ? null : query.getUserId());
        String module = optionalText(query == null ? null : query.getModule(), 64, "module");
        String operation = optionalText(
                query == null ? null : query.getOperation(),
                128,
                "operation"
        );
        Integer result = parseResult(query == null ? null : query.getResult());
        String traceId = optionalText(query == null ? null : query.getTraceId(), 64, "trace_id");
        TimeRange timeRange = resolveTimeRange(
                query == null ? null : query.getCreatedFrom(),
                query == null ? null : query.getCreatedTo()
        );
        List<SortSpec> sorts = parseSort(query == null ? null : query.getSort());

        // 每个用户输入都通过 eq/ge/lt 参数绑定进入 SQL，不拼接字符串，避免注入。
        LambdaQueryWrapper<SysOperLogDO> wrapper = Wrappers.lambdaQuery();
        if (userId != null) {
            wrapper.eq(SysOperLogDO::getUserId, userId);
        }
        if (module != null) {
            wrapper.eq(SysOperLogDO::getModule, module);
        }
        if (operation != null) {
            wrapper.eq(SysOperLogDO::getOperation, operation);
        }
        if (result != null) {
            wrapper.eq(SysOperLogDO::getResult, result);
        }
        if (traceId != null) {
            wrapper.eq(SysOperLogDO::getTraceId, traceId);
        }
        wrapper.ge(SysOperLogDO::getCreatedAt, timeRange.from());
        wrapper.lt(SysOperLogDO::getCreatedAt, timeRange.to());
        applySort(wrapper, sorts);

        Page<SysOperLogDO> selected = operLogMapper.selectPage(new Page<>(pageNo, pageSize), wrapper);
        List<SysOperLogDO> records = selected == null || selected.getRecords() == null
                ? List.of()
                : selected.getRecords();
        long total = selected == null ? 0L : selected.getTotal();
        List<OperationLogItemVO> items = records.stream().map(this::toItem).toList();
        // hasMore 通过 total 与实际页尾比较计算，不依赖数据库方言的额外查询结果。
        return new OperationLogPageVO(
                items,
                total,
                pageNo,
                pageSize,
                total > (long) pageNo * pageSize
        );
    }

    /**
     * 查询单条日志详情。
     *
     * <p>详情是最容易泄露业务参数的入口，因此读取后再次经过 LogSanitizer；
     * 即使历史数据曾经绕过写入侧脱敏，也不会原样返回给前端。</p>
     */
    @Override
    @Transactional(readOnly = true)
    public OperationLogDetailVO detail(Long id) {
        requirePlatformGlobalAdmin();
        SysOperLogDO log = id == null ? null : operLogMapper.selectById(id);
        if (log == null) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), "操作日志不存在");
        }
        return new OperationLogDetailVO(
                String.valueOf(log.getId()),
                log.getUserId() == null ? null : String.valueOf(log.getUserId()),
                log.getModule(),
                log.getOperation(),
                resultLabel(log.getResult()),
                log.getRequestUri(),
                log.getRequestMethod(),
                log.getIp(),
                log.getDurationMs(),
                log.getTraceId(),
                logSanitizer.sanitizeJson(log.getParams()),
                toOffsetDateTime(log.getCreatedAt())
        );
    }

    /**
     * 校验当前用户为平台全局管理员。
     *
     * <p>方法级权限只说明“拥有 system:log:list”，仍可能存在组织级范围角色。
     * 因此这里再读取 EffectiveScope，只有 GLOBAL 才允许查看跨组织的全平台日志。</p>
     */
    private void requirePlatformGlobalAdmin() {
        EffectiveScope scope = organizationScopeService.loadCurrentRequired();
        if (!scope.global()) {
            throw new BizException(
                    ErrorCode.DATA_FORBIDDEN.getCode(),
                    "仅平台全局管理员可查看操作日志"
            );
        }
    }

    /** 校验页码：未传默认 1，传入则必须为正整数。 */
    private int pageNumber(OperationLogPageQuery query) {
        int value = query == null || query.getPage() == null ? 1 : query.getPage();
        if (value < 1) {
            throw invalid("page 必须大于等于 1");
        }
        return value;
    }

    /** 校验每页数量：默认 20，范围 1～100，防止一次拉取过大结果集。 */
    private int pageSize(OperationLogPageQuery query) {
        int value = query == null || query.getSize() == null
                ? DEFAULT_PAGE_SIZE
                : query.getSize();
        if (value < 1 || value > MAX_PAGE_SIZE) {
            throw invalid("size 必须在 1～100 之间");
        }
        return value;
    }

    /** 用户 ID 过滤只接受正整数，避免 0 和负数产生无意义查询条件。 */
    private Long validateUserId(Long userId) {
        if (userId != null && userId <= 0) {
            throw invalid("user_id 必须大于 0");
        }
        return userId;
    }

    /** 可选字符串统一 trim、限制长度并转为 null，保证查询条件可预测。 */
    private String optionalText(String raw, int maxLength, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (value.length() > maxLength) {
            throw invalid(field + " 长度不能超过 " + maxLength);
        }
        return value;
    }

    /**
     * 解析执行结果过滤值。
     *
     * <p>SUCCESS 和 0 等价；其他值必须是 1～999999 的十进制正整数，
     * 不会接受负数、前导零或异常错误类名，防止内部状态被当作查询接口暴露。</p>
     */
    private Integer parseResult(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if ("SUCCESS".equals(value) || "0".equals(value)) {
            return 0;
        }
        if (!value.matches("[1-9][0-9]{0,5}")) {
            throw invalid("result 必须为 SUCCESS、0 或 1～999999 的错误码");
        }
        int code = Integer.parseInt(value);
        if (code > MAX_RESULT_CODE) {
            throw invalid("result 必须为 SUCCESS、0 或 1～999999 的错误码");
        }
        return code;
    }

    /**
     * 解析查询时间窗口并转换为业务时区。
     *
     * <p>两个边界必须同时出现或同时省略；省略时取最近 30 天。显式范围必须有序且不超过 90 天。
     * OffsetDateTime 先转 Instant 再换为上海本地时间，确保不同时区客户端表达的是同一绝对时刻。</p>
     */
    private TimeRange resolveTimeRange(OffsetDateTime createdFrom, OffsetDateTime createdTo) {
        if ((createdFrom == null) != (createdTo == null)) {
            throw invalid("created_from 与 created_to 必须同时提供");
        }
        Instant from;
        Instant to;
        if (createdFrom == null) {
            to = clock.instant();
            from = to.minus(DEFAULT_RANGE);
        } else {
            from = createdFrom.toInstant();
            to = createdTo.toInstant();
            if (from.isAfter(to)) {
                throw invalid("created_from 不能晚于 created_to");
            }
            if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
                throw invalid("时间范围不能超过 90 天");
            }
        }
        return new TimeRange(
                LocalDateTime.ofInstant(from, BUSINESS_ZONE),
                LocalDateTime.ofInstant(to, BUSINESS_ZONE)
        );
    }

    /**
     * 解析并校验排序表达式。
     *
     * <p>格式为逗号分隔的“字段”或“-字段”，最多两个字段且字段不能重复；字段必须在白名单内。
     * 未显式包含 id 时自动追加 {@code -id}，以时间、结果等非唯一字段排序时仍保证分页稳定。</p>
     */
    private List<SortSpec> parseSort(String rawSort) {
        String value = rawSort == null || rawSort.isBlank()
                ? "-created_at,-id"
                : rawSort.trim();
        String[] tokens = value.split(",", -1);
        if (tokens.length > 2) {
            throw invalid("sort 最多允许两个字段");
        }
        List<SortSpec> sorts = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String token : tokens) {
            String item = token.trim();
            if (item.isEmpty()) {
                throw invalid("sort 字段不能为空");
            }
            boolean descending = item.startsWith("-");
            String field = descending ? item.substring(1) : item;
            if (!SORT_FIELDS.contains(field)) {
                throw invalid("sort 字段不在白名单内");
            }
            if (!seen.add(field)) {
                throw invalid("sort 字段不能重复");
            }
            sorts.add(new SortSpec(field, descending));
        }
        if (!seen.contains("id")) {
            sorts.add(new SortSpec("id", true));
        }
        return sorts;
    }

    /** 按白名单把排序规格映射到实体 getter，默认使用降序标志。 */
    private void applySort(LambdaQueryWrapper<SysOperLogDO> wrapper, List<SortSpec> sorts) {
        for (SortSpec sort : sorts) {
            boolean ascending = !sort.descending();
            switch (sort.field()) {
                case "created_at" ->
                        wrapper.orderBy(true, ascending, SysOperLogDO::getCreatedAt);
                case "duration_ms" ->
                        wrapper.orderBy(true, ascending, SysOperLogDO::getDurationMs);
                case "result" ->
                        wrapper.orderBy(true, ascending, SysOperLogDO::getResult);
                case "id" ->
                        wrapper.orderBy(true, ascending, SysOperLogDO::getId);
                default -> throw invalid("sort 字段不在白名单内");
            }
        }
    }

    /** 将数据库实体转换为列表项；不包含 params 等可能较大的字段。 */
    private OperationLogItemVO toItem(SysOperLogDO log) {
        return new OperationLogItemVO(
                String.valueOf(log.getId()),
                log.getUserId() == null ? null : String.valueOf(log.getUserId()),
                log.getModule(),
                log.getOperation(),
                resultLabel(log.getResult()),
                log.getRequestUri(),
                log.getTraceId(),
                log.getDurationMs(),
                toOffsetDateTime(log.getCreatedAt())
        );
    }

    /** 对外把数字结果码 0 规范化为 SUCCESS，非 0 保留数字便于定位业务错误。 */
    private String resultLabel(Integer result) {
        return result == null || result == 0 ? "SUCCESS" : String.valueOf(result);
    }

    /** 将数据库中的上海本地时间显式转换为带时区的 OffsetDateTime，避免浏览器误判时区。 */
    private OffsetDateTime toOffsetDateTime(LocalDateTime value) {
        return value == null ? null : value.atZone(BUSINESS_ZONE).toOffsetDateTime();
    }

    /** 生成统一的 400/10001 参数错误。 */
    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    /** 查询时间范围的内部值对象，from 包含、to 不包含。 */
    private record TimeRange(LocalDateTime from, LocalDateTime to) {
    }

    /** 已通过白名单的排序项，field 为数据库列对应的逻辑字段名。 */
    private record SortSpec(String field, boolean descending) {
    }
}
