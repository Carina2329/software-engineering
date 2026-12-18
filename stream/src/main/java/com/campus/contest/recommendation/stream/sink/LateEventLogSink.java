package com.campus.contest.recommendation.stream.sink;

import com.campus.contest.recommendation.stream.event.BehaviorEvent;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.metrics.Counter;
import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 记录超过水位线的行为事件，供答辩和运行监控观察。
 *
 * <p>这些事件已经被事件时间窗口分流到侧输出；本 Sink 只增加指标并记录
 * 非敏感元数据，不自动回补窗口，也不写数据库或消息 Topic。</p>
 */
public final class LateEventLogSink extends RichSinkFunction<BehaviorEvent> {

    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(LateEventLogSink.class);

    private transient Counter lateEventCounter;

    @Override
    public void open(Configuration parameters) {
        lateEventCounter = getRuntimeContext()
                .getMetricGroup()
                .counter("late_recommendation_events");
    }

    @Override
    public void invoke(BehaviorEvent event, Context context) {
        if (lateEventCounter != null) {
            lateEventCounter.inc();
        }
        LOG.warn(
                "Late recommendation behavior event eventId={} userId={} category={} occurredAtEpochMs={}; "
                        + "the first version records it for observability only and does not replay it",
                event.getEventId(),
                event.getUserId(),
                event.getCategory(),
                event.occurredAtMillis()
        );
    }
}
