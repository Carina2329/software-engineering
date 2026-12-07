package com.campus.contest.recommendation.stream.event;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.flink.api.common.serialization.DeserializationSchema;
import org.apache.flink.api.common.typeinfo.TypeInformation;
import org.apache.flink.connector.kafka.source.reader.deserializer.KafkaRecordDeserializationSchema;
import org.apache.flink.util.Collector;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;

/**
 * Kafka 原始字节到 {@link BehaviorEvent} 的转换器。
 *
 * <p>单条坏 JSON、空消息或字段不完整的数据会被记录警告并丢弃；第一版不建设
 * 死信队列，因此用这种方式保证一个异常事件不会让整个流作业反复失败重启。</p>
 */
public class BehaviorEventKafkaDeserializer
        implements KafkaRecordDeserializationSchema<BehaviorEvent> {

    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(
            BehaviorEventKafkaDeserializer.class
    );

    private transient ObjectMapper objectMapper;

    /** Flink 每消费一条 Kafka 记录调用一次；只有合法事件才向下游 emit。 */
    @Override
    public void deserialize(
            ConsumerRecord<byte[], byte[]> record,
            Collector<BehaviorEvent> out
    ) throws IOException {
        BehaviorEvent event = deserializeValue(record.value());
        if (event != null) {
            out.collect(event);
        }
    }

    /**
     * 解析并验证一条事件。
     *
     * <p>方法声明 IOException 是 Flink 反序列化 SPI 的要求，但内部主动把
     * 可恢复的单条解析错误转换成 null，避免坏数据阻断整个消费任务。</p>
     */
    BehaviorEvent deserializeValue(byte[] payload) throws IOException {
        if (payload == null || payload.length == 0) {
            return null;
        }
        try {
            BehaviorEvent event = mapper().readValue(payload, BehaviorEvent.class);
            normalize(event);
            if (!event.isValid()) {
                LOG.warn("Dropping invalid recommendation behavior event");
                return null;
            }
            return event;
        } catch (IOException | RuntimeException exception) {
            LOG.warn("Dropping malformed recommendation behavior event", exception);
            return null;
        }
    }

    /** 去除外部 JSON 中字符串两侧空白，避免 " MATH_MODELING " 形成独立分类键。 */
    private void normalize(BehaviorEvent event) {
        if (event == null) {
            return;
        }
        event.setEventId(trimToNull(event.getEventId()));
        event.setUserId(trimToNull(event.getUserId()));
        event.setEventType(trimToNull(event.getEventType()));
        event.setContestId(trimToNull(event.getContestId()));
        event.setCategory(trimToNull(event.getCategory()));
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private ObjectMapper mapper() {
        if (objectMapper == null) {
            objectMapper = new ObjectMapper()
                    .registerModule(new JavaTimeModule())
                    .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE);
        }
        return objectMapper;
    }

    /** 告诉 Flink 该 schema 产生的事件类型。 */
    @Override
    public TypeInformation<BehaviorEvent> getProducedType() {
        return TypeInformation.of(BehaviorEvent.class);
    }

    /** 算子初始化时创建 ObjectMapper；延迟到 open 更符合 Flink 生命周期。 */
    @Override
    public void open(DeserializationSchema.InitializationContext context) throws Exception {
        KafkaRecordDeserializationSchema.super.open(context);
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE);
    }
}
