package com.campus.contest.module.contest.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.contest.entity.ContestTopicDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ContestTopicMapper extends BaseMapper<ContestTopicDO> {

    @Select("""
            SELECT *
              FROM contest_topic
             WHERE track_id = #{trackId}
               AND deleted = 0
               AND status = 1
             ORDER BY sort_order, id
            """)
    List<ContestTopicDO> selectEnabledByTrack(@Param("trackId") Long trackId);

    @Select("""
            SELECT *
              FROM contest_topic
             WHERE track_id = #{trackId}
               AND deleted = 0
             ORDER BY sort_order, id
            """)
    List<ContestTopicDO> selectByTrack(@Param("trackId") Long trackId);

    @Select("""
            SELECT COUNT(*)
              FROM contest_topic
             WHERE track_id = #{trackId}
               AND deleted = 0
               AND status = 1
            """)
    long countEnabledByTrack(@Param("trackId") Long trackId);

    @Select("""
            SELECT COUNT(*)
              FROM contest_topic
             WHERE track_id = #{trackId}
               AND deleted = 0
               AND status = 1
               AND topic_code = #{topicCode}
            """)
    long countEnabledByCode(
            @Param("trackId") Long trackId,
            @Param("topicCode") String topicCode
    );

    @Select("""
            SELECT COUNT(*)
              FROM contest_topic
             WHERE track_id = #{trackId}
               AND deleted = 0
               AND status = 1
               AND topic_code = #{topicCode}
               AND id <> #{excludedId}
            """)
    long countEnabledByCodeExcluding(
            @Param("trackId") Long trackId,
            @Param("topicCode") String topicCode,
            @Param("excludedId") Long excludedId
    );
}
