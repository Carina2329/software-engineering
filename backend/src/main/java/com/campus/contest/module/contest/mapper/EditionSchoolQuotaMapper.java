package com.campus.contest.module.contest.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.contest.entity.EditionSchoolQuotaDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 届次-学校名额 Mapper（持久化事务 / 行锁 / 软删恢复相关示例）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：竞赛管理 → contest 模块持久化层，继承 BaseMapper。</li>
 *   <li>方法分组：
 *       <ul>
 *         <li>{@link #selectByEditionForUpdate}：按届次锁定全部名额行（含已软删行）；</li>
 *         <li>{@link #updateMaxTeams}：更新上限并把软删行原地恢复（deleted 置回 0）；</li>
 *         <li>{@link #softDeleteIfUnused}：仅当 used_teams = 0 时才允许软删除。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li><b>为什么用 FOR UPDATE</b>：配置名额（写 max_teams）与报名占用名额（used_teams + 1，见
 *       RegistrationSupportMapper）会并发操作同一行；先用 {@code SELECT ... FOR UPDATE} 锁住该届次下
 *       全部名额行，再在事务内比较 used_teams 与 max_teams，避免“上限被下调到低于已占用数”等竞态。</li>
 *   <li><b>软删口径</b>：edition_school_quota 有 deleted 字段且实体标了 @TableLogic，
 *       但重新配置名额时需要看到已软删除且 used_teams = 0 的旧行，在原行上恢复（保留历史 id 与关联），
 *       因此 selectByEditionForUpdate 故意不过滤 deleted = 0；调用方 EditionServiceImpl 在内存中
 *       显式区分 deleted 状态并写审计，used_teams &gt; 0 的已删除行会拒绝恢复。</li>
 *   <li><b>软删保护</b>：softDeleteIfUnused 的 WHERE 里同时带 deleted = 0 与 used_teams = 0，
 *       只有没人占用的有效名额行才能被删除；影响行数由调用方判断是否成功。</li>
 *   <li><b>版本号</b>：每次更新都 version = version + 1，配合外层事务与行锁维护并发一致性。</li>
 * </ul>
 */
@Mapper
public interface EditionSchoolQuotaMapper extends BaseMapper<EditionSchoolQuotaDO> {

    /**
     * 故意不过滤 deleted = 0：重新配置学校名额时需要看到已软删除但 used_teams = 0 的旧行，
     * 以便在原行上恢复（updateMaxTeams 会把 deleted 置回 0）；used_teams > 0 的已删除行会拒绝恢复。
     * 调用方 EditionServiceImpl 在内存中显式区分 deleted 状态并写审计。
     */
    @Select("""
            SELECT *
              FROM edition_school_quota
             WHERE edition_id = #{editionId}
             ORDER BY school_id
             FOR UPDATE
            """)
    List<EditionSchoolQuotaDO> selectByEditionForUpdate(
            @Param("editionId") Long editionId
    );

    /**
     * 更新某学校名额上限，并把该行恢复为未删除（deleted = 0）；
     * 同时 version + 1，是否允许恢复由调用方根据 used_teams 预先判断。
     */
    @Update("""
            UPDATE edition_school_quota
               SET max_teams = #{maxTeams},
                   deleted = 0,
                   updated_at = #{now},
                   updated_by = #{operatorId},
                   version = version + 1
             WHERE id = #{id}
            """)
    int updateMaxTeams(
            @Param("id") Long id,
            @Param("maxTeams") Integer maxTeams,
            @Param("operatorId") Long operatorId,
            @Param("now") LocalDateTime now
    );

    /**
     * 逻辑删除一条名额：仅当该行未删除且 used_teams = 0（没有队伍占用）时才生效；
     * WHERE 条件本身承担了并发保护，返回 0 表示不允许删除。
     */
    @Update("""
            UPDATE edition_school_quota
               SET deleted = 1,
                   updated_at = #{now},
                   updated_by = #{operatorId},
                   version = version + 1
             WHERE id = #{id}
               AND deleted = 0
               AND used_teams = 0
            """)
    int softDeleteIfUnused(
            @Param("id") Long id,
            @Param("operatorId") Long operatorId,
            @Param("now") LocalDateTime now
    );
}