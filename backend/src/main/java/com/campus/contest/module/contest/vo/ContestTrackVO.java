package com.campus.contest.module.contest.vo;

import com.campus.contest.module.contest.entity.ContestTrackDO;
import com.campus.contest.module.contest.enums.TrackTopicMode;
import com.fasterxml.jackson.annotation.JsonProperty;

/** 赛道详情响应，同时包含配置值、实时占用数和默认赛道标记。 */
public record ContestTrackVO(
        String id,
        @JsonProperty("edition_id") String editionId,
        @JsonProperty("track_name") String trackName,
        @JsonProperty("track_description") String trackDescription,
        @JsonProperty("topic_mode") String topicMode,
        @JsonProperty("single_topic_title") String singleTopicTitle,
        @JsonProperty("single_topic_description") String singleTopicDescription,
        @JsonProperty("max_teams") Integer maxTeams,
        @JsonProperty("occupied_count") int occupiedCount,
        int status,
        @JsonProperty("is_default") boolean isDefault,
        boolean visible,
        @JsonProperty("sort_order") int sortOrder,
        int version
) {

    /** 把赛道实体转换成接口模型；数据库中的 0/1 标记在这里转成 boolean。 */
    public static ContestTrackVO from(ContestTrackDO track) {
        return new ContestTrackVO(
                String.valueOf(track.getId()),
                String.valueOf(track.getEditionId()),
                track.getTrackName(),
                track.getTrackDescription(),
                TrackTopicMode.parse(track.getTopicMode()).name(),
                track.getSingleTopicTitle(),
                track.getSingleTopicDescription(),
                track.getMaxTeams(),
                track.getOccupiedCount() == null ? 0 : track.getOccupiedCount(),
                track.getStatus() == null ? 1 : track.getStatus(),
                Integer.valueOf(1).equals(track.getIsDefault()),
                Integer.valueOf(1).equals(track.getVisible()),
                track.getSortOrder() == null ? 0 : track.getSortOrder(),
                track.getVersion()
        );
    }
}
