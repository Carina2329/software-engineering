package com.campus.contest.module.contest.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ContestTrackMapper extends BaseMapper<ContestTrackDO> {

    @Select("""
            SELECT *
              FROM contest_track
             WHERE id = #{trackId}
               AND deleted = 0
             FOR UPDATE
            """)
    ContestTrackDO selectByIdForUpdate(@Param("trackId") Long trackId);

    @Select("""
            SELECT *
              FROM contest_track
             WHERE edition_id = #{editionId}
               AND deleted = 0
             ORDER BY is_default DESC, sort_order, id
             FOR UPDATE
            """)
    List<ContestTrackDO> selectByEditionForUpdate(@Param("editionId") Long editionId);

    @Select("""
            SELECT *
              FROM contest_track
             WHERE edition_id = #{editionId}
               AND deleted = 0
             ORDER BY sort_order, id
            """)
    List<ContestTrackDO> selectByEdition(@Param("editionId") Long editionId);

    @Select("""
            SELECT *
              FROM contest_track
             WHERE edition_id = #{editionId}
               AND deleted = 0
               AND status = 1
             ORDER BY sort_order, id
            """)
    List<ContestTrackDO> selectEnabledByEdition(@Param("editionId") Long editionId);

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
