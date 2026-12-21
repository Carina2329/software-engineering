package com.campus.contest.recommendation.stream.window;

import com.campus.contest.recommendation.stream.event.BehaviorEvent;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证窗口聚合器对每条已通过去重的事件只增加 1，并支持累加器合并。 */
class ViewCountAggregateTest {

    /** 两条输入应得到结果 2，两个并行累加器 2 和 3 合并为 5。 */
    @Test
    void incrementsOneViewPerAcceptedEvent() {
        ViewCountAggregate aggregate = new ViewCountAggregate();
        Long count = aggregate.createAccumulator();
        BehaviorEvent event = new BehaviorEvent(
                "event-1",
                "101",
                "contest_detail_viewed",
                "8",
                "MATH_MODELING",
                OffsetDateTime.parse("2026-11-28T18:30:00+08:00")
        );

        count = aggregate.add(event, count);
        count = aggregate.add(event, count);

        assertThat(aggregate.getResult(count)).isEqualTo(2L);
        assertThat(aggregate.merge(2L, 3L)).isEqualTo(5L);
    }
}
