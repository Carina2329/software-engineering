package com.campus.contest.module.contest.vo;

import com.campus.contest.module.contest.entity.ContestTopicDO;
import com.fasterxml.jackson.annotation.JsonProperty;

public record ContestTopicVO(
        String id,
        @JsonProperty("track_id") String trackId,
        @JsonProperty("topic_code") String topicCode,
        @JsonProperty("topic_name") String topicName,
        @JsonProperty("topic_description") String topicDescription,
        int status,
        @JsonProperty("sort_order") int sortOrder,
        int version
) {

    public static ContestTopicVO from(ContestTopicDO topic) {
        return new ContestTopicVO(
                String.valueOf(topic.getId()),
                topic.getTrackId() == null ? null : String.valueOf(topic.getTrackId()),
                topic.getTopicCode(),
                topic.getTopicName(),
                topic.getTopicDescription(),
                topic.getStatus() == null ? 1 : topic.getStatus(),
                topic.getSortOrder() == null ? 0 : topic.getSortOrder(),
                topic.getVersion()
        );
    }
}
