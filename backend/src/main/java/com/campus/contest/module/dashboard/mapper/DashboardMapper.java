package com.campus.contest.module.dashboard.mapper;

import com.campus.contest.module.dashboard.dto.DashboardDeadlineRow;
import com.campus.contest.module.dashboard.dto.DashboardLevelCountRow;
import com.campus.contest.module.dashboard.vo.DashboardProvinceSchoolVO;
import com.campus.contest.module.dashboard.vo.DashboardUserRoleVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 数字大屏总览的只读统计查询 Mapper。
 *
 * <p>所有统计均直接读取业务库现有表，不建立额外汇总表；查询口径通过
 * {@code deleted = 0}、{@code status = 1} 等条件限定有效数据。时间范围参数由
 * 服务层按上海业务时区计算后传入数据库本地时间，因此 SQL 中直接比较时间列即可。
 * 省份相关统计只纳入能在 {@code CN_PROVINCE} 字典中匹配到有效省份项的数据，
 * 避免无效省份编码进入统计结果。</p>
 */
@Mapper
public interface DashboardMapper {

    /**
     * 统计有效学校数量。
     *
     * <p>口径：组织类型为 SCHOOL、启用且未删除，并且其 {@code province_code}
     * 能关联到启用且未删除的 {@code CN_PROVINCE} 字典项；按组织 ID 去重计数，
     * 保证字典项关联不会放大结果。</p>
     */
    // SQL 说明：按组织 ID 去重统计有效学校数量。
    // 关联 sys_dict_item 与 sys_dict_type，限定省份编码匹配启用且未删除的 CN_PROVINCE 字典项。
    // WHERE 条件限定组织类型为 SCHOOL、状态启用且未删除。
    @Select("""
            SELECT COUNT(DISTINCT o.id)
            FROM organization o
            JOIN sys_dict_item di
              ON di.item_value = o.province_code
             AND di.status = 1
             AND di.deleted = 0
            JOIN sys_dict_type dt
              ON dt.id = di.dict_type_id
             AND dt.dict_code = 'CN_PROVINCE'
             AND dt.status = 1
             AND dt.deleted = 0
            WHERE o.org_type = 'SCHOOL'
              AND o.status = 1
              AND o.deleted = 0
            """)
    long countEffectiveSchools();

    /** 统计启用且未删除的用户数量。 */
    // SQL 说明：统计 sys_user 中状态启用且未删除的用户数量。
    @Select("SELECT COUNT(1) FROM sys_user WHERE status = 1 AND deleted = 0")
    long countActiveUsers();

    /**
     * 统计当前处于报名阶段的届次数量。
     *
     * <p>口径：未删除、状态为启用（{@code status = 1}），且报名截止时间不早于
     * 传入的当前时间。</p>
     */
    // SQL 说明：统计未删除、启用且报名截止时间不早于 #{now} 的届次数量。
    @Select("""
            SELECT COUNT(1)
            FROM contest_edition
            WHERE deleted = 0
              AND status = 1
              AND register_deadline >= #{now}
            """)
    long countRegisteringEditions(@Param("now") LocalDateTime now);

    /**
     * 统计待审核的学校归属申请数量。
     *
     * <p>口径：启用且未删除、已填写学校 ID，且学校归属校验状态为 PENDING 的用户。</p>
     */
    // SQL 说明：统计启用且未删除、已填写学校 ID 且学校归属校验状态为 PENDING 的用户数量。
    @Select("""
            SELECT COUNT(1)
            FROM sys_user
            WHERE status = 1
              AND deleted = 0
              AND school_id IS NOT NULL
              AND school_verification_status = 'PENDING'
            """)
    long countPendingAffiliations();

    /** 统计未删除的竞赛系列数量（不限制状态）。 */
    // SQL 说明：统计 contest 表中未删除的竞赛系列数量。
    @Select("SELECT COUNT(1) FROM contest WHERE deleted = 0")
    long countContestSeries();

    /**
     * 统计已发布届次数量。
     *
     * <p>口径：未删除且状态不为草稿（{@code status <> 0}）。</p>
     */
    // SQL 说明：统计未删除且状态不为草稿（status <> 0）的届次数量。
    @Select("SELECT COUNT(1) FROM contest_edition WHERE deleted = 0 AND status <> 0")
    long countPublishedEditions();

    /**
     * 按竞赛级别分组统计届次数量。
     *
     * <p>只统计未删除且级别属于 SCHOOL、PROVINCE、NATIONAL 的届次，不对届次
     * 状态做过滤；结果只包含实际有数据的级别，缺失级别由服务层补 0。</p>
     */
    // SQL 说明：只统计未删除且级别属于 SCHOOL/PROVINCE/NATIONAL 的届次，按级别分组计数。
    // 不按届次状态过滤，结果只包含有数据的级别，缺失级别由服务层补 0。
    @Select("""
            SELECT level, COUNT(1) AS count
            FROM contest_edition
            WHERE deleted = 0
              AND level IN ('SCHOOL', 'PROVINCE', 'NATIONAL')
            GROUP BY level
            """)
    List<DashboardLevelCountRow> selectLevelDistribution();

    /**
     * 按省份统计有效学校数量并返回省份名称。
     *
     * <p>口径与 {@link #countEffectiveSchools()} 一致：只统计启用且未删除、
     * 能匹配有效 {@code CN_PROVINCE} 字典项的 SCHOOL 组织；按组织 ID 去重计数，
     * 结果按学校数量降序、省份编码升序排列，保证顺序稳定。</p>
     */
    // SQL 说明：按省份编码与字典项名称分组统计有效学校数量，口径与 countEffectiveSchools 一致。
    // 关联 CN_PROVINCE 字典校验省份有效，按学校数降序、省份编码升序排列保证结果顺序稳定。
    @Select("""
            SELECT o.province_code,
                   di.item_label AS province_name,
                   COUNT(DISTINCT o.id) AS school_count
            FROM organization o
            JOIN sys_dict_item di
              ON di.item_value = o.province_code
             AND di.status = 1
             AND di.deleted = 0
            JOIN sys_dict_type dt
              ON dt.id = di.dict_type_id
             AND dt.dict_code = 'CN_PROVINCE'
             AND dt.status = 1
             AND dt.deleted = 0
            WHERE o.org_type = 'SCHOOL'
              AND o.status = 1
              AND o.deleted = 0
            GROUP BY o.province_code, di.item_label
            ORDER BY school_count DESC, o.province_code ASC
            """)
    List<DashboardProvinceSchoolVO> selectProvinceSchools();

    /**
     * 按角色统计当前有效分配的用户数量。
     *
     * <p>口径：角色未删除；用户角色关联启用、未删除且在 {@code now} 时刻处于
     * 有效期区间（{@code valid_from} 为空或已生效，{@code valid_to} 为空或未过期）；
     * 用户本身启用且未删除。按用户 ID 去重计数，避免同一用户重复关联导致的放大；
     * 结果按角色 ID 升序排列。</p>
     */
    // SQL 说明：按角色统计当前有效分配的用户数量。
    // 关联条件限定用户角色启用、未删除且在 #{now} 时刻处于有效期区间。
    // 只统计启用且未删除的用户，按用户 ID 去重计数，结果按角色 ID 升序排列。
    @Select("""
            SELECT r.role_code,
                   r.role_name,
                   COUNT(DISTINCT u.id) AS user_count
            FROM sys_role r
            JOIN sys_user_role ur
              ON ur.role_id = r.id
             AND ur.status = 1
             AND ur.deleted = 0
             AND (ur.valid_from IS NULL OR ur.valid_from <= #{now})
             AND (ur.valid_to IS NULL OR ur.valid_to > #{now})
            JOIN sys_user u
              ON u.id = ur.user_id
             AND u.status = 1
             AND u.deleted = 0
            WHERE r.deleted = 0
            GROUP BY r.id, r.role_code, r.role_name
            ORDER BY r.id
            """)
    List<DashboardUserRoleVO> selectUserRoles(@Param("now") LocalDateTime now);

    /**
     * 查询指定时间窗口内即将截止报名的届次列表。
     *
     * <p>口径：届次未删除、状态为启用，报名截止时间位于 {@code [now, end)} 区间；
     * 关联所属竞赛系列取竞赛名称。按报名截止时间升序、届次 ID 升序排列，并限制
     * 返回条数。</p>
     *
     * @param now   窗口起点（含），数据库本地时间
     * @param end   窗口终点（不含），数据库本地时间
     * @param limit 最大返回条数
     */
    // SQL 说明：查询未删除、启用且报名截止时间位于 [now, end) 区间的届次。
    // 关联竞赛系列取竞赛名称，按报名截止时间升序、届次 ID 升序排列，并限制返回条数。
    @Select("""
            SELECT e.id AS edition_id,
                   e.edition_name,
                   c.contest_name,
                   e.level,
                   e.register_deadline
            FROM contest_edition e
            JOIN contest c ON c.id = e.contest_id
            WHERE e.deleted = 0
              AND e.status = 1
              AND e.register_deadline >= #{now}
              AND e.register_deadline < #{end}
            ORDER BY e.register_deadline ASC, e.id ASC
            LIMIT #{limit}
            """)
    List<DashboardDeadlineRow> selectUpcomingDeadlines(
            @Param("now") LocalDateTime now,
            @Param("end") LocalDateTime end,
            @Param("limit") int limit
    );
}
