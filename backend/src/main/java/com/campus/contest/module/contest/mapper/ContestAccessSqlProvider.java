package com.campus.contest.module.contest.mapper;

import java.util.List;
import java.util.Set;
import java.util.StringJoiner;

/**
 * 竞赛/届次动态 SQL 提供器。
 *
 * <p>核心职责是把 {@link ContestAccessCriteria} 转成参数化 SQL：普通用户按 PUBLIC、
 * 本校 SCHOOL、本省 PROVINCE 和明确授权 UNLISTED 过滤；管理员按全局、组织、省份或
 * 具体届次范围过滤。动态拼接的只有受控结构，用户输入始终使用 #{...} 绑定。</p>
 */
public class ContestAccessSqlProvider {

    /**
     * 允许出现在 ORDER BY 中的列。
     *
     * <p>ORDER BY 的列名不能使用 JDBC 参数绑定，所以必须采用白名单，绝不能把请求中的排序字符串原样拼入 SQL。</p>
     */
    private static final Set<String> ALLOWED_SORT_COLUMNS = Set.of(
            "c.created_at",
            "c.contest_name",
            "c.level",
            "e.created_at",
            "e.edition_name",
            "e.year",
            "e.status"
    );

    /** 生成竞赛系列分页查询，并附加安全排序子句。 */
    public String selectContestPage(ContestAccessCriteria criteria) {
        return contestBase(criteria) + order(criteria, "c.created_at");
    }

    /** 生成按 ID 查询竞赛系列的 SQL，权限过滤仍由 contestBase 统一附加。 */
    public String selectContestById(ContestAccessCriteria criteria) {
        return contestBase(criteria) + " AND c.id = #{criteria.contestId}";
    }

    /** 生成竞赛下全部可见届次查询，用于详情页展示届次列表。 */
    public String selectEditionList(ContestAccessCriteria criteria) {
        return editionBase(criteria) + order(criteria, "e.created_at");
    }

    /** 生成届次分页查询；分页由 MyBatis-Plus 拦截器完成，这里只生成条件。 */
    public String selectEditionPage(ContestAccessCriteria criteria) {
        return editionBase(criteria) + order(criteria, "e.created_at");
    }

    /** 生成按届次 ID 查询 SQL，适合同时完成“存在性 + 可见性”判断。 */
    public String selectEditionById(ContestAccessCriteria criteria) {
        return editionBase(criteria) + " AND e.id = #{criteria.editionId}";
    }

    /**
     * 组装竞赛系列的 FROM/WHERE 主体。
     *
     * <p>普通用户只有在至少存在一个可见届次时才能看到竞赛系列，因此把可见性写成
     * EXISTS 子查询；管理员则跳过这一层，由具体届次查询继续做范围限制。</p>
     */
    private String contestBase(ContestAccessCriteria criteria) {
        StringBuilder sql = new StringBuilder("""
                SELECT c.*
                FROM contest c
                WHERE c.deleted = 0
                """);
        if (hasText(criteria.getKeyword())) {
            sql.append("""
                     AND (c.contest_name LIKE CONCAT('%', #{criteria.keyword}, '%')
                       OR c.organizer LIKE CONCAT('%', #{criteria.keyword}, '%'))
                    """);
        }
        if (hasText(criteria.getSeriesLevel())) {
            sql.append(" AND c.level = #{criteria.seriesLevel}");
        }
        sql.append(" AND ").append(contestAccessExpression(criteria));
        return sql.toString();
    }

    /**
     * 组装届次的 FROM/WHERE 主体。
     *
     * <p>先排除逻辑删除记录，再追加请求筛选条件，最后拼接由授权服务计算的数据范围表达式。</p>
     */
    private String editionBase(ContestAccessCriteria criteria) {
        StringBuilder sql = new StringBuilder("""
                SELECT e.*
                FROM contest_edition e
                WHERE e.deleted = 0
                """);
        if (criteria.getContestId() != null) {
            sql.append(" AND e.contest_id = #{criteria.contestId}");
        }
        if (criteria.getYear() != null) {
            sql.append(" AND e.year = #{criteria.year}");
        }
        if (criteria.getStatus() != null) {
            sql.append(" AND e.status = #{criteria.status}");
        }
        if (hasText(criteria.getLevel())) {
            sql.append(" AND e.level = #{criteria.level}");
        }
        if (criteria.getOwnerOrgId() != null) {
            sql.append(" AND e.owner_org_id = #{criteria.ownerOrgId}");
        }
        if (hasText(criteria.getProvinceCode())) {
            sql.append(" AND e.province_code = #{criteria.provinceCode}");
        }
        if (criteria.getSchoolId() != null) {
            sql.append(" AND e.school_id = #{criteria.schoolId}");
        }
        if (hasText(criteria.getVisibility())) {
            sql.append(" AND e.visibility = #{criteria.visibility}");
        }
        sql.append(" AND ").append(editionAccessExpression(criteria, "e"));
        return sql.toString();
    }

    /** 竞赛系列本身是全局目录，普通用户通过“是否存在可见届次”间接判断可见性。 */
    private String contestAccessExpression(ContestAccessCriteria criteria) {
        // 竞赛系列是全局目录；具体届次的可见性和管理范围仍在 editionBase 中过滤。
        if (criteria.isManager()) {
            return "1 = 1";
        }
        String alias = "visible_edition";
        String expression = ordinaryVisibilityExpression(criteria, alias);
        return "EXISTS (SELECT 1 FROM contest_edition " + alias
                + " WHERE " + alias + ".deleted = 0 AND " + expression
                + " AND " + alias + ".contest_id = c.id)";
    }

    /** 根据调用者角色选择普通可见性表达式或管理员范围表达式。 */
    private String editionAccessExpression(ContestAccessCriteria criteria, String alias) {
        return criteria.isManager()
                ? managerScopeExpression(criteria, alias)
                : ordinaryVisibilityExpression(criteria, alias);
    }

    /**
     * 生成普通用户的可见范围：非草稿，并且至少满足 PUBLIC、本校、本省、授权 UNLISTED 之一。
     *
     * <p>学校/省份条件只在用户确实有对应归属时才拼入，避免 null 参与 SQL 比较。</p>
     */
    private String ordinaryVisibilityExpression(ContestAccessCriteria criteria, String alias) {
        StringBuilder expression = new StringBuilder(alias)
                .append(".status <> 0 AND (")
                .append(alias).append(".visibility = 'PUBLIC'");
        if (criteria.getViewerSchoolId() != null) {
            expression.append(" OR (").append(alias).append(".visibility = 'SCHOOL' AND ")
                    .append(alias).append(".school_id = #{criteria.viewerSchoolId})");
        }
        if (criteria.getViewerProvinceCode() != null) {
            expression.append(" OR (").append(alias).append(".visibility = 'PROVINCE' AND ")
                    .append(alias).append(".province_code = CONCAT('', ")
                    .append("#{criteria.viewerProvinceCode}))");
        }
        if (!criteria.getEventIds().isEmpty()) {
            expression.append(" OR (").append(alias).append(".visibility = 'UNLISTED' AND ")
                    .append(alias).append(".id IN (");
            appendPlaceholders(expression, criteria.getEventIds(), "eventIds");
            expression.append("))");
        }
        return expression.append(")").toString();
    }

    /** 生成管理员范围：全局管理员直接通过，否则必须命中组织、省份或明确届次授权之一。 */
    private String managerScopeExpression(ContestAccessCriteria criteria, String alias) {
        if (criteria.isGlobal()) {
            return "1 = 1";
        }
        StringBuilder expression = new StringBuilder("(1 = 0");
        appendIn(
                expression,
                criteria.getOrganizationIds(),
                alias,
                "owner_org_id",
                "organizationIds"
        );
        appendIn(
                expression,
                criteria.getProvinceCodes(),
                alias,
                "province_code",
                "provinceCodes"
        );
        appendIn(expression, criteria.getEventIds(), alias, "id", "eventIds");
        return expression.append(")").toString();
    }

    /** 向 IN 条件追加一个非空集合；空集合不产生 `IN ()` 非法 SQL。 */
    private void appendIn(
            StringBuilder sql,
            List<Long> values,
            String alias,
            String column,
            String property
    ) {
        if (values == null || values.isEmpty()) {
            return;
        }
        sql.append(" OR ").append(alias).append(".").append(column).append(" IN (");
        appendPlaceholders(sql, values, property);
        sql.append(")");
    }

    /** 按集合长度生成 `#{criteria.xxx[0]}` 形式的 MyBatis 占位符，保证参数化绑定。 */
    private void appendPlaceholders(
            StringBuilder sql,
            List<Long> values,
            String property
    ) {
        StringJoiner placeholders = new StringJoiner(", ");
        for (int index = 0; index < values.size(); index++) {
            placeholders.add("#{criteria." + property + "[" + index + "]}");
        }
        sql.append(placeholders);
    }

    /** 校验排序方向和列名，不合法时回退到默认排序，保证 ORDER BY 不可注入。 */
    private String order(ContestAccessCriteria criteria, String defaultColumn) {
        String column = hasText(criteria.getSortColumn())
                && ALLOWED_SORT_COLUMNS.contains(criteria.getSortColumn())
                ? criteria.getSortColumn()
                : defaultColumn;
        String direction = "ASC".equals(criteria.getSortDirection()) ? "ASC" : "DESC";
        return " ORDER BY " + column + " " + direction;
    }

    /** 判断字符串是否包含非空白内容。 */
    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
