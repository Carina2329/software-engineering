package com.campus.contest.recommendation.stream.window;

import com.campus.contest.recommendation.stream.event.BehaviorEvent;
import org.apache.flink.api.common.functions.AggregateFunction;

/**
 * 计算一个窗口内有效浏览事件的累计数量。
 *
 * <p>累加器使用基本类型 {@code Long}，窗口状态小且易于 checkpoint。事件在进入
 * 该聚合器前已经完成消费侧 event_id 去重，因此这里不再重复判断身份。</p>
 */
public class ViewCountAggregate implements AggregateFunction<BehaviorEvent, Long, Long> {

    /** Flink 聚合函数序列化版本号。 */
    private static final long serialVersionUID = 1L;

    /** 每个新窗口从 0 开始累计。 */
    @Override
    public Long createAccumulator() {
        return 0L;
    }

    /** 收到一条合法浏览事件时计数加一。 */
    @Override
    public Long add(BehaviorEvent value, Long accumulator) {
        return accumulator + 1L;
    }

    /** 聚合结果就是最终窗口次数。 */
    @Override
    public Long getResult(Long accumulator) {
        return accumulator;
    }

    /** 为可能发生并行状态合并保留标准合并语义。 */
    @Override
    public Long merge(Long left, Long right) {
        return left + right;
    }
}
