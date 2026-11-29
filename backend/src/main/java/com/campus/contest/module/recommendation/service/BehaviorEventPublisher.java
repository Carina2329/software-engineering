package com.campus.contest.module.recommendation.service;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.recommendation.dto.ContestBehaviorEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * 行为事件 Kafka 生产者。使用 application.yml 中的公共 Kafka 配置，
 * 同步等待 broker ACK 后再向调用方报告成功。
 */
@Service
public class BehaviorEventPublisher {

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

    public void publish(Long userId, ContestBehaviorEvent event) {
        try {
            kafkaTemplate.send(topic, String.valueOf(userId), event)
                    .get(ACK_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable(exception);
        } catch (Exception exception) {
            throw unavailable(exception);
        }
    }

    private BizException unavailable(Throwable cause) {
        BizException exception = new BizException(
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode(),
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getMessage()
        );
        exception.initCause(cause);
        return exception;
    }
}
