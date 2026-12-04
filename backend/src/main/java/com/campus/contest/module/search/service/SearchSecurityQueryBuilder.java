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
 * EP-109 与 EP-110 共用的唯一安全过滤器。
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

    public Query build(ContestAccessCriteria criteria) {
        if (criteria.isManager()) {
            return managerScopeQuery(criteria);
        }
        return ordinaryUserQuery(criteria);
    }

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

    private Query anyOf(List<Query> clauses) {
        return Query.of(query -> query.bool(bool -> bool
                .should(clauses)
                .minimumShouldMatch("1")
        ));
    }

    private Query term(String field, String value) {
        return Query.of(query -> query.term(term -> term
                .field(field)
                .value(FieldValue.of(value))
        ));
    }

    private Query terms(String field, List<String> values) {
        return Query.of(query -> query.terms(term -> term
                .field(field)
                .terms(termValues -> termValues.value(
                        values.stream().map(FieldValue::of).toList()
                ))
        ));
    }

    private List<String> stringValues(List<Long> values) {
        return values.stream().map(String::valueOf).toList();
    }
}
