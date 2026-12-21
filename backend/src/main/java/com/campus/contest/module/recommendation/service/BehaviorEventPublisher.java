package com.campus.contest.module.recommendation.service;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.recommendation.dto.ContestBehaviorEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * 行为事件 Kafka 生产者。
 *
 * <p>使用应用公共 Kafka 连接配置，不另建消息平台。发送时以 {@code user_id} 作为
 * 消息 key，并同步等待 broker ACK。这里选择同步 ACK 是为了让 EP-100 能明确
 * 区分“已投递”和“Kafka 当前不可用”，代价是一次上报最多增加 5 秒等待。</p>
 */
@Service
public class BehaviorEventPublisher {

    /** broker 暂不可用时最多等待的发送确认时间。 */
    private static final long ACK_TIMEOUT_MILLIS = 5_000L;

    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final String topic;

    public BehaviorEventPublisher(
            KafkaTemplate<String, Object> kafkaTemplate,
            @Value("${app.recommendation.kafka.topic:contest-behavior}") String topic
    ) {
        this.kafkaTemplate = kafkaTemplate;
        this.topic = topic;
    }

    /**
     * 将标准化事件发送到推荐 Topic。
     *
     * <p>成功返回只代表 Kafka broker 已确认接收，不代表 Flink 完成计算。任何
     * 发送异常都会转换成推荐链路统一错误码，避免把 Kafka 地址、认证信息或
     * 底层堆栈直接暴露给前端。</p>
     */
    public void publish(Long userId, ContestBehaviorEvent event) {
        try {
            kafkaTemplate.send(topic, String.valueOf(userId), event)
                    .get(ACK_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            // 恢复线程中断标记，避免上层线程池吞掉中断信号。
            Thread.currentThread().interrupt();
            throw unavailable(exception);
        } catch (Exception exception) {
            throw unavailable(exception);
        }
    }

    /** 保留原始异常作为 cause 供服务端日志排查，对外只暴露稳定业务错误。 */
    private BizException unavailable(Throwable cause) {
        BizException exception = new BizException(
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode(),
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getMessage()
        );
        exception.initCause(cause);
        return exception;
    }
}
