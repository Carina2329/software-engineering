package com.campus.contest.module.search.service;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import com.campus.contest.module.contest.enums.EditionStatus;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * EP-118 与 EP-119 共用的唯一安全过滤器。
 *
 * 普通用户：状态白名单 + PUBLIC/SCHOOL/PROVINCE/已授权 UNLISTED。
 * 管理员：沿用 EffectiveScope，global 不加范围过滤，否则按组织、省份、赛事授权过滤。
 */
@Component
public class SearchSecurityQueryBuilder {

    public static final String FIELD_STATUS = "status";
    public static final String FIELD_VISIBILITY = "visibility";
    public static final String FIELD_SCHOOL_ID = "school_id";
    public static final String FIELD_PROVINCE_CODE = "province_code";
    public static final String FIELD_OWNER_ORG_ID = "owner_org_id";
    public static final String FIELD_EDITION_ID = "edition_id";

    private static final List<String> ORDINARY_VISIBLE_STATUSES = Arrays.stream(EditionStatus.values())
            .filter(EditionStatus::isVisibleToOrdinaryUser)
            .map(Enum::name)
            .toList();

    /**
     * 生成 EP-118 与 EP-119 共用的数据安全条件。
     *
     * <p>返回值只描述“当前主体能看哪些文档”，不负责关键词匹配。正式搜索把
     * 它放进 bool.filter，联想的二次过滤也使用同一方法，避免两条接口慢慢形成
     * 两套不同的权限规则。</p>
     */
    public Query build(ContestAccessCriteria criteria) {
        if (criteria.isManager()) {
            return managerScopeQuery(criteria);
        }
        return ordinaryUserQuery(criteria);
    }

    /**
     * 普通用户必须同时满足状态白名单和至少一个可见范围。
     *
     * <p>学校或省份缺失时只跳过相应分支；PUBLIC 始终保留。UNLISTED 同时限制
     * visibility 和 edition_id，不能把所有 UNLISTED 数据当成公开数据。</p>
     */
    private Query ordinaryUserQuery(ContestAccessCriteria criteria) {
        List<Query> visibilityClauses = new ArrayList<>();
        visibilityClauses.add(term(FIELD_VISIBILITY, "PUBLIC"));
        if (criteria.getViewerSchoolId() != null) {
            visibilityClauses.add(Query.of(query -> query.bool(bool -> bool
                    .filter(term(FIELD_VISIBILITY, "SCHOOL"))
                    .filter(term(FIELD_SCHOOL_ID, String.valueOf(criteria.getViewerSchoolId())))
            )));
        }
        if (criteria.getViewerProvinceCode() != null) {
            visibilityClauses.add(Query.of(query -> query.bool(bool -> bool
                    .filter(term(FIELD_VISIBILITY, "PROVINCE"))
                    .filter(term(FIELD_PROVINCE_CODE, String.valueOf(criteria.getViewerProvinceCode())))
            )));
        }
        if (!criteria.getEventIds().isEmpty()) {
            visibilityClauses.add(Query.of(query -> query.bool(bool -> bool
                    .filter(term(FIELD_VISIBILITY, "UNLISTED"))
                    .filter(terms(FIELD_EDITION_ID, stringValues(criteria.getEventIds())))
            )));
        }
        return Query.of(query -> query.bool(bool -> bool
                .filter(terms(FIELD_STATUS, ORDINARY_VISIBLE_STATUSES))
                .filter(anyOf(visibilityClauses))
        ));
    }

    /**
     * 管理员使用现有 EffectiveScope：全局管理员不加范围；组织、省份和赛事授权
     * 三者取并集。非全局管理员如果三种范围都为空，必须 match_none。
     */
    private Query managerScopeQuery(ContestAccessCriteria criteria) {
        if (criteria.isGlobal()) {
            return Query.of(query -> query.matchAll(matchAll -> matchAll));
        }
        List<Query> scopeClauses = new ArrayList<>();
        if (!criteria.getOrganizationIds().isEmpty()) {
            scopeClauses.add(terms(
                    FIELD_OWNER_ORG_ID,
                    stringValues(criteria.getOrganizationIds())
            ));
        }
        if (!criteria.getProvinceCodes().isEmpty()) {
            scopeClauses.add(terms(
                    FIELD_PROVINCE_CODE,
                    stringValues(criteria.getProvinceCodes())
            ));
        }
        if (!criteria.getEventIds().isEmpty()) {
            scopeClauses.add(terms(
                    FIELD_EDITION_ID,
                    stringValues(criteria.getEventIds())
            ));
        }
        if (scopeClauses.isEmpty()) {
            return Query.of(query -> query.matchNone(matchNone -> matchNone));
        }
        return anyOf(scopeClauses);
    }

    /** 明确要求 should 子句至少命中一个，保证权限组合语义稳定。 */
    private Query anyOf(List<Query> clauses) {
        return Query.of(query -> query.bool(bool -> bool
                .should(clauses)
                .minimumShouldMatch("1")
        ));
    }

    /** 构造 keyword 字段的精确匹配。 */
    private Query term(String field, String value) {
        return Query.of(query -> query.term(term -> term
                .field(field)
                .value(FieldValue.of(value))
        ));
    }

    /** 构造 keyword 字段的多值精确匹配。 */
    private Query terms(String field, List<String> values) {
        return Query.of(query -> query.terms(term -> term
                .field(field)
                .terms(termValues -> termValues.value(
                        values.stream().map(FieldValue::of).toList()
                ))
        ));
    }

    /**
     * ES 中的业务 ID 一律保存成 keyword 字符串，这里同步转换查询值，
     * 避免 Long 和 String 类型不一致导致筛不中。
     */
    private List<String> stringValues(List<Long> values) {
        return values.stream().map(String::valueOf).toList();
    }
}
