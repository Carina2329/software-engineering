package com.campus.contest.module.contest.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 竞赛模块只读查询的团队/报名辅助 Mapper，用于统计占用和锁定某届次的报名记录。 */
@Mapper
public interface ContestTeamMapper {

    /** 统计某届次下未删除队伍数量；该数字用于判断赛道或学校名额是否已有实际占用。 */
    @Select("SELECT COUNT(*) FROM team WHERE edition_id = #{editionId} AND deleted = 0")
    long countByEditionId(@Param("editionId") Long editionId);

    /**
     * 选中某届次最早的一条有效报名记录并加行锁。
     *
     * <p>这里不是为了修改报名记录，而是利用同一行作为事务串行化锚点：同一届次并发创建/修改赛道时，
     * 都先争抢这把数据库锁，避免两个事务同时通过“没有占用”的检查。没有报名记录时返回 null。</p>
     */
    @Select("""
            SELECT id
              FROM team_registration
             WHERE edition_id = #{editionId}
               AND deleted = 0
             ORDER BY id
             LIMIT 1
             FOR UPDATE
            """)
    Long selectFirstRegistrationIdForUpdate(@Param("editionId") Long editionId);
}
