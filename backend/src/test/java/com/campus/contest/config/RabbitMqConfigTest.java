package com.campus.contest.config;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RabbitMQ 认证 OTP 拓扑声明、重试队列 TTL、DLQ 和绑定关系。
 *
 * <p>验证方式：JUnit 5，覆盖对应业务规则、边界条件与异常分支。</p>
 */
class RabbitMqConfigTest {

    @Test
    void retryQueueHasThirtySecondTtlAndDeadLettersBackToMainExchange() {
        Queue queue = new RabbitMqConfig().emailOtpRetryQueue(
                "auth.otp.retry.queue",
                "auth.otp.exchange",
                "auth.otp.send",
                30_000L
        );

        assertEquals(30_000, queue.getArguments().get("x-message-ttl"));
        assertEquals("auth.otp.exchange", queue.getArguments().get("x-dead-letter-exchange"));
        assertEquals("auth.otp.send", queue.getArguments().get("x-dead-letter-routing-key"));
        assertTrue(queue.isDurable());
    }

    @Test
    void sendQueueDeadLettersToDlq() {
        Queue queue = new RabbitMqConfig().emailOtpSendQueue(
                "auth.otp.send.queue",
                "auth.otp.dlx",
                "auth.otp.dlq"
        );

        assertEquals("auth.otp.dlx", queue.getArguments().get("x-dead-letter-exchange"));
        assertEquals("auth.otp.dlq", queue.getArguments().get("x-dead-letter-routing-key"));
        assertTrue(queue.isDurable());
    }

    @Test
    void durableTopologyDoesNotAddQueueLimitsOrChangeDeadLetterTtl() {
        RabbitMqConfig config = new RabbitMqConfig();
        DirectExchange exchange = config.emailOtpExchange("auth.otp.exchange");
        DirectExchange deadLetterExchange = config.emailOtpDeadLetterExchange("auth.otp.dlx");
        Queue sendQueue = config.emailOtpSendQueue(
                "auth.otp.send.queue",
                "auth.otp.dlx",
                "auth.otp.dlq"
        );
        Queue retryQueue = config.emailOtpRetryQueue(
                "auth.otp.retry.queue",
                "auth.otp.exchange",
                "auth.otp.send",
                30_000L
        );
        Queue deadLetterQueue = config.emailOtpDeadLetterQueue("auth.otp.dlq");

        assertTrue(exchange.isDurable());
        assertTrue(deadLetterExchange.isDurable());
        assertTrue(sendQueue.isDurable());
        assertTrue(retryQueue.isDurable());
        assertTrue(deadLetterQueue.isDurable());

        assertNoForbiddenQueueArguments(sendQueue);
        assertNoForbiddenQueueArguments(retryQueue);
        assertNoForbiddenQueueArguments(deadLetterQueue);
        assertFalse(deadLetterQueue.getArguments().containsKey("x-message-ttl"));
    }

    private void assertNoForbiddenQueueArguments(Queue queue) {
        assertFalse(queue.getArguments().containsKey("x-max-length"));
        assertFalse(queue.getArguments().containsKey("x-overflow"));
        assertFalse(queue.getArguments().containsKey("x-single-active-consumer"));
    }
}
