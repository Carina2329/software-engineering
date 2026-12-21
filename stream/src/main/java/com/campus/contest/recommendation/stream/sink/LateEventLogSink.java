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

    /** Flink Sink 序列化版本号。 */
    private static final long serialVersionUID = 1L;
    /** 只记录非敏感迟到元数据；不写消息内容，也不回补窗口。 */
    private static final Logger LOG = LoggerFactory.getLogger(LateEventLogSink.class);

    /** Flink 指标：迟到事件累计数量。 */
    private transient Counter lateEventCounter;

    /** 任务启动时注册迟到事件 Counter。 */
    @Override
    public void open(Configuration parameters) {
        lateEventCounter = getRuntimeContext()
                .getMetricGroup()
                .counter("late_recommendation_events");
    }

    /** 每收到一条侧输出迟到事件，指标加一并记录可观测日志。 */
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
