package com.campus.contest.module.contest.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.contest.entity.ContestTopicDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 固定赛题表 Mapper，提供按赛道查询、过滤启用状态和检查题目标识唯一性的 SQL。 */
@Mapper
public interface ContestTopicMapper extends BaseMapper<ContestTopicDO> {

    /** 查询某赛道下启用的固定赛题，按 sort_order 和 id 稳定排序。 */
    @Select("""
            SELECT *
              FROM contest_topic
             WHERE track_id = #{trackId}
               AND deleted = 0
               AND status = 1
             ORDER BY sort_order, id
            """)
    List<ContestTopicDO> selectEnabledByTrack(@Param("trackId") Long trackId);

    /** 查询某赛道下全部未删除赛题，管理端需要看到停用题目。 */
    @Select("""
            SELECT *
              FROM contest_topic
             WHERE track_id = #{trackId}
               AND deleted = 0
             ORDER BY sort_order, id
            """)
    List<ContestTopicDO> selectByTrack(@Param("trackId") Long trackId);

    /** 统计某赛道启用题目数；某些赛题模式要求至少存在一定数量的启用题目。 */
    @Select("""
            SELECT COUNT(*)
              FROM contest_topic
             WHERE track_id = #{trackId}
               AND deleted = 0
               AND status = 1
            """)
    long countEnabledByTrack(@Param("trackId") Long trackId);

    /** 检查同一赛道内是否已存在相同编码的启用题目。 */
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

    /** 更新题目时检查编码冲突，并排除当前题目自身的 ID。 */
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
