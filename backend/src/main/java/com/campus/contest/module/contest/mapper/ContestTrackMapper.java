package com.campus.contest.module.contest.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 报名赛道表 Mapper，提供锁定查询、管理视图、学生可见视图和默认赛道查询。 */
@Mapper
public interface ContestTrackMapper extends BaseMapper<ContestTrackDO> {

    /** 按赛道 ID 加行锁读取，防止编辑时与报名并发修改同一赛道。 */
    @Select("""
            SELECT *
              FROM contest_track
             WHERE id = #{trackId}
               AND deleted = 0
             FOR UPDATE
            """)
    ContestTrackDO selectByIdForUpdate(@Param("trackId") Long trackId);

    /** 锁定某届次下全部未删除赛道，并按默认赛道、排序号稳定排列。 */
    @Select("""
            SELECT *
              FROM contest_track
             WHERE edition_id = #{editionId}
               AND deleted = 0
             ORDER BY is_default DESC, sort_order, id
             FOR UPDATE
            """)
    List<ContestTrackDO> selectByEditionForUpdate(@Param("editionId") Long editionId);

    /** 查询某届次全部赛道（包含停用/隐藏），供管理端编辑页面使用。 */
    @Select("""
            SELECT *
              FROM contest_track
             WHERE edition_id = #{editionId}
               AND deleted = 0
             ORDER BY sort_order, id
            """)
    List<ContestTrackDO> selectByEdition(@Param("editionId") Long editionId);

    /** 查询某届次所有启用赛道；不检查 visible，用于发布前的完整性校验。 */
    @Select("""
            SELECT *
              FROM contest_track
             WHERE edition_id = #{editionId}
               AND deleted = 0
               AND status = 1
             ORDER BY sort_order, id
            """)
    List<ContestTrackDO> selectEnabledByEdition(@Param("editionId") Long editionId);

    /** 查询学生可见赛道：必须同时启用且 visible=1。 */
    @Select("""
            SELECT *
              FROM contest_track
             WHERE edition_id = #{editionId}
               AND deleted = 0
               AND status = 1
               AND visible = 1
             ORDER BY sort_order, id
            """)
    List<ContestTrackDO> selectVisibleByEdition(@Param("editionId") Long editionId);

    /** 查询创建届次时自动生成、在学生页面隐藏的默认赛道。 */
    @Select("""
            SELECT *
              FROM contest_track
             WHERE edition_id = #{editionId}
               AND deleted = 0
               AND is_default = 1
             ORDER BY id
            LIMIT 1
            """)
    ContestTrackDO selectDefaultByEdition(@Param("editionId") Long editionId);
}
