package com.campus.contest.module.contest.service;

import com.campus.contest.module.contest.dto.ContestTopicCreateRequest;
import com.campus.contest.module.contest.dto.ContestTopicUpdateRequest;
import com.campus.contest.module.contest.dto.ContestTrackCreateRequest;
import com.campus.contest.module.contest.dto.ContestTrackUpdateRequest;
import com.campus.contest.module.contest.vo.ContestTopicVO;
import com.campus.contest.module.contest.vo.ContestTrackVersionVO;
import com.campus.contest.module.contest.vo.ContestTrackVO;
import com.campus.contest.module.contest.vo.ContestTopicVersionVO;

import java.util.List;

/** 赛道与固定赛题业务接口。 */
public interface ContestTrackService {

    /** 学生视图：只返回启用且 visible=1 的赛道。 */
    List<ContestTrackVO> listStudentTracks(Long editionId);

    /** 管理视图：返回全部未删除赛道和占用数量。 */
    List<ContestTrackVO> listManageTracks(Long editionId);

    /** 创建赛道；校验届次可编辑、名额约束、幂等和审计。 */
    ContestTrackVersionVO createTrack(
            Long editionId,
            ContestTrackCreateRequest request,
            String idempotencyKey
    );

    /** 编辑赛道；显式区分未传 max_teams 与传 null，并阻止破坏已有报名数据的修改。 */
    ContestTrackVersionVO updateTrack(
            Long trackId,
            ContestTrackUpdateRequest request,
            String idempotencyKey
    );

    /** 查询赛道下固定赛题；管理员 includeDisabled=true 可看到停用题目。 */
    List<ContestTopicVO> listTopics(Long trackId, boolean includeDisabled);

    /** 新建固定赛题，并检查题目编码在当前赛道内唯一。 */
    ContestTopicVersionVO createTopic(
            Long trackId,
            ContestTopicCreateRequest request,
            String idempotencyKey
    );

    /** 修改固定赛题，按版本号处理并发并保证发布后冻结规则。 */
    ContestTopicVersionVO updateTopic(
            Long topicId,
            ContestTopicUpdateRequest request,
            String idempotencyKey
    );
}
