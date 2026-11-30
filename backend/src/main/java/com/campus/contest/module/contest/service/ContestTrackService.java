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

public interface ContestTrackService {

    List<ContestTrackVO> listStudentTracks(Long editionId);

    List<ContestTrackVO> listManageTracks(Long editionId);

    ContestTrackVersionVO createTrack(
            Long editionId,
            ContestTrackCreateRequest request,
            String idempotencyKey
    );

    ContestTrackVersionVO updateTrack(
            Long trackId,
            ContestTrackUpdateRequest request,
            String idempotencyKey
    );

    List<ContestTopicVO> listTopics(Long trackId, boolean includeDisabled);

    ContestTopicVersionVO createTopic(
            Long trackId,
            ContestTopicCreateRequest request,
            String idempotencyKey
    );

    ContestTopicVersionVO updateTopic(
            Long topicId,
            ContestTopicUpdateRequest request,
            String idempotencyKey
    );
}
