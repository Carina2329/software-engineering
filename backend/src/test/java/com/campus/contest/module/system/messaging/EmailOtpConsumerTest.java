package com.campus.contest.module.system.messaging;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.system.enums.EmailOtpScene;
import com.campus.contest.module.system.service.EmailOtpChallengeStore;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * OTP 消费者手动 ACK、租约幂等、重试 TTL 和 DLQ。
 *
 * <p>验证方式：JUnit 5 + Mockito，覆盖对应业务规则、边界条件与异常分支。</p>
 */
@ExtendWith(MockitoExtension.class)
class EmailOtpConsumerTest {

    private static final Instant NOW = Instant.parse("2026-12-18T00:00:00Z");

    @Mock
    private EmailOtpChallengeStore challengeStore;
    @Mock
    private MailDeliveryStateService deliveryStateService;
    @Mock
    private RabbitTemplate rabbitTemplate;
    @Mock
    private JavaMailSender mailSender;
    @Mock
    private Channel channel;
    @Mock
    private Clock clock;
    @InjectMocks
    private EmailOtpConsumer consumer;

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
        ReflectionTestUtils.setField(consumer, "mailFrom", "no-reply@example.com");
        ReflectionTestUtils.setField(consumer, "exchange", "auth.otp.exchange");
        ReflectionTestUtils.setField(consumer, "retryRoutingKey", "auth.otp.retry");
        ReflectionTestUtils.setField(consumer, "maxRetries", 3);
        ReflectionTestUtils.setField(consumer, "maxBusyRechecks", 3);
        ReflectionTestUtils.setField(consumer, "retryDelayMs", 30_000L);
        ReflectionTestUtils.setField(consumer, "messageTtlMs", 300_000L);
        ReflectionTestUtils.setField(consumer, "confirmTimeoutMs", 5000L);
    }

    @Test
    void sendsCurrentChallengeAndMarksSentWithOwner() throws Exception {
        EmailOtpMessage message = message("challenge-1", 0, 0);
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ACQUIRED, "owner-1"));

        consumer.onMessage(message, channel, 10L);

        verify(mailSender).send(any(SimpleMailMessage.class));
        verify(deliveryStateService).markSent(
                eq("challenge-1"), eq("owner-1"), eq(message.expiresAt()));
        verify(channel).basicAck(10L, false);
    }

    @Test
    void duplicateSentMessageIsAcknowledgedWithoutSending() throws Exception {
        EmailOtpMessage message = message("challenge-1", 0, 0);
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ALREADY_SENT, null));

        consumer.onMessage(message, channel, 11L);

        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        verify(channel).basicAck(11L, false);
    }

    @Test
    void busyLeaseCreatesDelayedRecheckWithRemainingTtl() throws Exception {
        EmailOtpMessage message = message("challenge-1", 0, 0);
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.BUSY, null));

        stubRetryPublishAck();

        consumer.onMessage(message, channel, 12L);

        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        verifyRetryPublished("challenge-1", 0, 1, 300_000L);
        verify(channel).basicAck(12L, false);
    }

    @Test
    void busyBeyondLimitIsRejectedToDlq() throws Exception {
        EmailOtpMessage message = message("challenge-1", 0, 3);
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.BUSY, null));

        consumer.onMessage(message, channel, 13L);

        verify(channel).basicNack(13L, false, false);
        verify(rabbitTemplate, never()).convertAndSend(
                any(String.class),
                any(String.class),
                any(EmailOtpMessage.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }

    @Test
    void mailFailurePublishesRetryWithRemainingTtlAndAcksOriginalMessage() throws Exception {
        EmailOtpMessage message = message(
                "challenge-1", 0, 0, NOW.plusSeconds(250)
        );
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ACQUIRED, "owner-1"));
        doThrow(new MailSendException("mail down"))
                .when(mailSender)
                .send(any(SimpleMailMessage.class));

        stubRetryPublishAck();

        consumer.onMessage(message, channel, 14L);

        verify(deliveryStateService).releaseLease("challenge-1", "owner-1");
        verifyRetryPublished("challenge-1", 1, 0, 250_000L);
        verify(channel).basicAck(14L, false);
    }

    @Test
    void redisOrChallengeExceptionPublishesRetryWithRemainingTtl() throws Exception {
        EmailOtpMessage message = message(
                "challenge-1", 0, 0, NOW.plusSeconds(240)
        );
        when(challengeStore.isCurrentAndActive(
                eq("challenge-1"),
                eq("student@example.edu"),
                eq(EmailOtpScene.LOGIN),
                any()
        )).thenThrow(new BizException(
                ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(),
                "redis down"
        ));

        stubRetryPublishAck();

        consumer.onMessage(message, channel, 15L);

        verifyRetryPublished("challenge-1", 1, 0, 240_000L);
        verify(channel).basicAck(15L, false);
    }

    @Test
    void nearExpiryMailFailureIsAcknowledgedWithoutRetryPublication() throws Exception {
        EmailOtpMessage message = message(
                "challenge-1", 0, 0, NOW.plusSeconds(20)
        );
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ACQUIRED, "owner-1"));
        doThrow(new MailSendException("mail down"))
                .when(mailSender)
                .send(any(SimpleMailMessage.class));

        consumer.onMessage(message, channel, 16L);

        verify(deliveryStateService).releaseLease("challenge-1", "owner-1");
        verify(rabbitTemplate, never()).convertAndSend(
                any(String.class),
                any(String.class),
                any(EmailOtpMessage.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
        verify(channel).basicAck(16L, false);
    }

    @Test
    void nearExpiryBusyRecheckIsAcknowledgedWithoutRetryPublication() throws Exception {
        EmailOtpMessage message = message(
                "challenge-1", 0, 0, NOW.plusSeconds(20)
        );
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.BUSY, null));

        consumer.onMessage(message, channel, 17L);

        verify(rabbitTemplate, never()).convertAndSend(
                any(String.class),
                any(String.class),
                any(EmailOtpMessage.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
        verify(channel).basicAck(17L, false);
    }

    @Test
    void retryExpirationIsCappedByMessageTtl() throws Exception {
        ReflectionTestUtils.setField(consumer, "messageTtlMs", 120_000L);
        EmailOtpMessage message = message(
                "challenge-1", 0, 0, NOW.plusSeconds(300)
        );
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ACQUIRED, "owner-1"));
        doThrow(new MailSendException("mail down"))
                .when(mailSender)
                .send(any(SimpleMailMessage.class));

        stubRetryPublishAck();

        consumer.onMessage(message, channel, 18L);

        verifyRetryPublished("challenge-1", 1, 0, 120_000L);
        verify(channel).basicAck(18L, false);
    }

    @Test
    void retryPublishFailureNacksOriginalWithoutRequeue() throws Exception {
        EmailOtpMessage message = message("challenge-1", 0, 0);
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ACQUIRED, "owner-1"));
        doThrow(new MailSendException("mail down"))
                .when(mailSender)
                .send(any(SimpleMailMessage.class));
        doThrow(new AmqpException("retry queue down"))
                .when(rabbitTemplate)
                .convertAndSend(
                        any(String.class),
                        any(String.class),
                        any(EmailOtpMessage.class),
                        any(MessagePostProcessor.class),
                        any(CorrelationData.class)
                );

        consumer.onMessage(message, channel, 19L);

        verify(deliveryStateService).releaseLease("challenge-1", "owner-1");
        verify(channel).basicNack(19L, false, false);
        verify(channel, never()).basicAck(19L, false);
    }

    @Test
    void retryPublishReturnedNacksOriginalWithoutRequeue() throws Exception {
        EmailOtpMessage message = message("challenge-1", 0, 0);
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ACQUIRED, "owner-1"));
        doThrow(new MailSendException("mail down"))
                .when(mailSender)
                .send(any(SimpleMailMessage.class));
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.setReturned(new ReturnedMessage(
                    new Message(new byte[0]),
                    312,
                    "NO_ROUTE",
                    "auth.otp.exchange",
                    "auth.otp.retry"
            ));
            correlation.getFuture().complete(new CorrelationData.Confirm(true, "ack"));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(),
                anyString(),
                any(EmailOtpMessage.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        consumer.onMessage(message, channel, 27L);

        verify(deliveryStateService).releaseLease("challenge-1", "owner-1");
        verify(channel).basicNack(27L, false, false);
        verify(channel, never()).basicAck(27L, false);
    }

    @Test
    void retryPublishNackNacksOriginalWithoutRequeue() throws Exception {
        EmailOtpMessage message = message("challenge-1", 0, 0);
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ACQUIRED, "owner-1"));
        doThrow(new MailSendException("mail down"))
                .when(mailSender)
                .send(any(SimpleMailMessage.class));
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(false, "nack"));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(),
                anyString(),
                any(EmailOtpMessage.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        consumer.onMessage(message, channel, 28L);

        verify(deliveryStateService).releaseLease("challenge-1", "owner-1");
        verify(channel).basicNack(28L, false, false);
        verify(channel, never()).basicAck(28L, false);
    }

    @Test
    void retryPublishConfirmTimeoutNacksOriginalWithoutRequeue() throws Exception {
        ReflectionTestUtils.setField(consumer, "confirmTimeoutMs", 20L);
        EmailOtpMessage message = message("challenge-1", 0, 0);
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ACQUIRED, "owner-1"));
        doThrow(new MailSendException("mail down"))
                .when(mailSender)
                .send(any(SimpleMailMessage.class));

        consumer.onMessage(message, channel, 29L);

        verify(rabbitTemplate).convertAndSend(
                eq("auth.otp.exchange"),
                eq("auth.otp.retry"),
                any(EmailOtpMessage.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
        verify(deliveryStateService).releaseLease("challenge-1", "owner-1");
        verify(channel).basicNack(29L, false, false);
        verify(channel, never()).basicAck(29L, false);
    }

    @Test
    void expiredMessageIsAcknowledgedWithoutSending() throws Exception {
        EmailOtpMessage message = new EmailOtpMessage(
                "challenge-1",
                "student@example.edu",
                EmailOtpScene.LOGIN,
                "123456",
                NOW.minusSeconds(1),
                "trace-1",
                false,
                0,
                0
        );

        consumer.onMessage(message, channel, 20L);

        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        verify(channel).basicAck(20L, false);
    }

    @Test
    void suppressedMessageIsAcknowledgedWithoutSending() throws Exception {
        EmailOtpMessage message = new EmailOtpMessage(
                "challenge-1",
                "student@example.edu",
                EmailOtpScene.LOGIN,
                "123456",
                NOW.plusSeconds(300),
                "trace-1",
                true,
                0,
                0
        );

        consumer.onMessage(message, channel, 21L);

        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        verify(channel).basicAck(21L, false);
    }

    @Test
    void oldChallengeIsAcknowledgedWithoutSending() throws Exception {
        EmailOtpMessage message = message("challenge-1", 0, 0);
        mockCurrentChallenge("challenge-1", false);

        consumer.onMessage(message, channel, 22L);

        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        verify(channel).basicAck(22L, false);
    }

    @Test
    void currentChallengeSendsOnceWhileDuplicateAndLateOldMessageAreDropped() throws Exception {
        EmailOtpMessage current = message("challenge-current", 0, 0);
        EmailOtpMessage duplicate = message("challenge-current", 0, 0);
        EmailOtpMessage stale = message("challenge-old", 0, 0);
        mockCurrentChallenge("challenge-current", true);
        mockCurrentChallenge("challenge-old", false);
        when(deliveryStateService.acquireLease("challenge-current"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ACQUIRED, "owner-current"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ALREADY_SENT, null));

        consumer.onMessage(current, channel, 23L);
        consumer.onMessage(duplicate, channel, 24L);
        consumer.onMessage(stale, channel, 25L);

        verify(mailSender, times(1)).send(any(SimpleMailMessage.class));
        verify(deliveryStateService).markSent(
                eq("challenge-current"),
                eq("owner-current"),
                eq(current.expiresAt())
        );
        verify(channel).basicAck(23L, false);
        verify(channel).basicAck(24L, false);
        verify(channel).basicAck(25L, false);
    }

    @Test
    void exceededRetryLimitIsRejectedToDeadLetterQueue() throws Exception {
        EmailOtpMessage message = message("challenge-1", 3, 0);
        mockCurrentChallenge("challenge-1", true);
        when(deliveryStateService.acquireLease("challenge-1"))
                .thenReturn(new MailDeliveryStateService.LeaseAcquireResult(
                        MailDeliveryStateService.AcquireResult.ACQUIRED, "owner-1"));
        doThrow(new MailSendException("mail down"))
                .when(mailSender)
                .send(any(SimpleMailMessage.class));

        consumer.onMessage(message, channel, 26L);

        verify(channel).basicNack(26L, false, false);
        verify(rabbitTemplate, never()).convertAndSend(
                any(String.class),
                any(String.class),
                any(EmailOtpMessage.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }

    private void mockCurrentChallenge(String challengeId, boolean current) {
        when(challengeStore.isCurrentAndActive(
                eq(challengeId),
                eq("student@example.edu"),
                eq(EmailOtpScene.LOGIN),
                any()
        )).thenReturn(current);
    }

    private void stubRetryPublishAck() {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, "ack"));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(),
                anyString(),
                any(EmailOtpMessage.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }

    private void verifyRetryPublished(
            String expectedChallengeId,
            int expectedRetryCount,
            int expectedBusyCheckCount,
            long expectedExpirationMs
    ) {
        ArgumentCaptor<MessagePostProcessor> processor =
                ArgumentCaptor.forClass(MessagePostProcessor.class);
        ArgumentCaptor<CorrelationData> correlation =
                ArgumentCaptor.forClass(CorrelationData.class);
        verify(rabbitTemplate).convertAndSend(
                eq("auth.otp.exchange"),
                eq("auth.otp.retry"),
                argThat((EmailOtpMessage value) ->
                        value.retryCount() == expectedRetryCount
                                && value.busyCheckCount() == expectedBusyCheckCount),
                processor.capture(),
                correlation.capture()
        );
        assertEquals(expectedChallengeId, correlation.getValue().getId());
        Message processed = processor.getValue().postProcessMessage(new Message(new byte[0]));
        assertEquals(
                String.valueOf(expectedExpirationMs),
                processed.getMessageProperties().getExpiration()
        );
        assertEquals(
                MessageDeliveryMode.PERSISTENT,
                processed.getMessageProperties().getDeliveryMode()
        );
    }

    private EmailOtpMessage message(String challengeId, int retryCount, int busyCheckCount) {
        return message(challengeId, retryCount, busyCheckCount, NOW.plusSeconds(300));
    }

    private EmailOtpMessage message(
            String challengeId,
            int retryCount,
            int busyCheckCount,
            Instant expiresAt
    ) {
        return new EmailOtpMessage(
                challengeId,
                "student@example.edu",
                EmailOtpScene.LOGIN,
                "123456",
                expiresAt,
                "trace-1",
                false,
                retryCount,
                busyCheckCount
        );
    }
}
