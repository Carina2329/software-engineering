package com.campus.contest.recommendation.stream.sink;

import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;

/**
 * 不执行额外持久化的终端算子。
 *
 * <p>实时推荐的实际副作用已经在窗口函数中写入 Redis。保留该 Sink 是为了给窗口
 * 结果一个明确下游，让 Flink 完整构建和监控有状态计算图。</p>
 */
public class NoOpSink<T> extends RichSinkFunction<T> {

    /** Flink Sink 序列化版本号。 */
    private static final long serialVersionUID = 1L;

    /** 有意的空实现：窗口结果已由窗口函数写入 Redis，这里不再产生第二个副作用。 */
    @Override
    public void invoke(T value, Context context) {
        // Redis 写入已在 PreferenceRedisWindowFunction 中完成，这里刻意不重复写。
    }
}
