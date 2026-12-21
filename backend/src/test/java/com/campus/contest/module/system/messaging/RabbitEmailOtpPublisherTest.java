package com.campus.contest.module.system.messaging;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.system.enums.EmailOtpScene;
import com.campus.contest.module.system.service.EmailOtpChallengeStore;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * RabbitMQ confirm、return、nack、超时和 challenge 回滚。
 *
 * <p>验证方式：JUnit 5 + Mockito，覆盖对应业务规则、边界条件与异常分支。</p>
 */
@ExtendWith(MockitoExtension.class)
class RabbitEmailOtpPublisherTest {

    @Mock
    private RabbitTemplate rabbitTemplate;
    @Mock
    private EmailOtpChallengeStore challengeStore;
    @InjectMocks
    private RabbitEmailOtpPublisher publisher;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(publisher, "exchange", "auth.otp.exchange");
        ReflectionTestUtils.setField(publisher, "routingKey", "auth.otp.send");
        ReflectionTestUtils.setField(publisher, "confirmTimeoutMs", 5000L);
        ReflectionTestUtils.setField(publisher, "messageTtlMs", 300000L);
    }

    @Test
    void publishFailureRollsBackChallengeOnceAndReturns50003() {
        doThrow(new AmqpException("broker down"))
                .when(rabbitTemplate)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));
        EmailOtpDispatchCommand command = command("challenge-1");

        BizException exception = assertThrows(BizException.class, () -> publisher.publish(command));

        assertEquals(ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(), exception.getCode());
        assertEquals(50003, exception.getCode());
        verify(challengeStore, times(1)).rollbackFailedDispatch(
                "challenge-1",
                "student@example.edu",
                EmailOtpScene.LOGIN
        );
        verifyNoMoreInteractions(challengeStore);
    }

    @Test
    void publisherNackRollsBackChallengeOnceAndReturns50003() {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(false, "nack"));
            return null;
        }).when(rabbitTemplate)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));
        EmailOtpDispatchCommand command = command("challenge-nack");

        BizException exception = assertThrows(BizException.class, () -> publisher.publish(command));

        assertEquals(50003, exception.getCode());
        verify(challengeStore, times(1)).rollbackFailedDispatch(
                "challenge-nack",
                "student@example.edu",
                EmailOtpScene.LOGIN
        );
        verifyNoMoreInteractions(challengeStore);
    }

    @Test
    void publisherReturnedMessageRollsBackChallengeOnceEvenWhenAckArrives() {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.setReturned(new ReturnedMessage(
                    new Message(new byte[0]),
                    312,
                    "NO_ROUTE",
                    "auth.otp.exchange",
                    "auth.otp.send"
            ));
            correlation.getFuture().complete(new CorrelationData.Confirm(true, "ack"));
            return null;
        }).when(rabbitTemplate)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));
        EmailOtpDispatchCommand command = command("challenge-returned");

        BizException exception = assertThrows(BizException.class, () -> publisher.publish(command));

        assertEquals(ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(), exception.getCode());
        assertEquals(50003, exception.getCode());
        verify(challengeStore, times(1)).rollbackFailedDispatch(
                "challenge-returned",
                "student@example.edu",
                EmailOtpScene.LOGIN
        );
        verifyNoMoreInteractions(challengeStore);
    }

    @Test
    void publisherConfirmTimeoutRollsBackChallengeOnceAndReturns50003() {
        ReflectionTestUtils.setField(publisher, "confirmTimeoutMs", 10L);
        doAnswer(invocation -> null).when(rabbitTemplate)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));
        EmailOtpDispatchCommand command = command("challenge-timeout");

        BizException exception = assertThrows(BizException.class, () -> publisher.publish(command));

        assertEquals(50003, exception.getCode());
        verify(challengeStore, times(1)).rollbackFailedDispatch(
                "challenge-timeout",
                "student@example.edu",
                EmailOtpScene.LOGIN
        );
        verifyNoMoreInteractions(challengeStore);
    }

    @Test
    void successfulPublishUsesPersistentDeliveryModeAndFiveMinuteExpiration() {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, "ack"));
            return null;
        }).when(rabbitTemplate)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));

        publisher.publish(command("challenge-ok"));

        ArgumentCaptor<MessagePostProcessor> processor = ArgumentCaptor.forClass(MessagePostProcessor.class);
        ArgumentCaptor<CorrelationData> correlation = ArgumentCaptor.forClass(CorrelationData.class);
        verify(rabbitTemplate).convertAndSend(
                eq("auth.otp.exchange"),
                eq("auth.otp.send"),
                any(EmailOtpMessage.class),
                processor.capture(),
                correlation.capture()
        );
        Message processed = processor.getValue().postProcessMessage(new Message(new byte[0]));

        assertEquals("challenge-ok", correlation.getValue().getId());
        assertEquals("300000", processed.getMessageProperties().getExpiration());
        assertEquals(MessageDeliveryMode.PERSISTENT, processed.getMessageProperties().getDeliveryMode());
        verifyNoInteractions(challengeStore);
    }

    @Test
    void everyRequiredFieldIsValidatedBeforePublishOrRollback() {
        Instant future = Instant.now().plusSeconds(300);
        List<EmailOtpDispatchCommand> invalidCommands = List.of(
                new EmailOtpDispatchCommand("", "student@example.edu", EmailOtpScene.LOGIN,
                        "123456", future, "trace-1", false),
                new EmailOtpDispatchCommand("challenge-1", null, EmailOtpScene.LOGIN,
                        "123456", future, "trace-1", false),
                new EmailOtpDispatchCommand("challenge-1", "not-an-email", EmailOtpScene.LOGIN,
                        "123456", future, "trace-1", false),
                new EmailOtpDispatchCommand("challenge-1", "student@example.edu", null,
                        "123456", future, "trace-1", false),
                new EmailOtpDispatchCommand("challenge-1", "student@example.edu", EmailOtpScene.LOGIN,
                        null, future, "trace-1", false),
                new EmailOtpDispatchCommand("challenge-1", "student@example.edu", EmailOtpScene.LOGIN,
                        "12345", future, "trace-1", false),
                new EmailOtpDispatchCommand("challenge-1", "student@example.edu", EmailOtpScene.LOGIN,
                        "123456", null, "trace-1", false),
                new EmailOtpDispatchCommand("challenge-1", "student@example.edu", EmailOtpScene.LOGIN,
                        "123456", Instant.now().minusSeconds(1), "trace-1", false),
                new EmailOtpDispatchCommand("challenge-1", "student@example.edu", EmailOtpScene.LOGIN,
                        "123456", future, null, false),
                new EmailOtpDispatchCommand("challenge-1", "student@example.edu", EmailOtpScene.LOGIN,
                        "123456", future, " ", false)
        );

        for (EmailOtpDispatchCommand invalidCommand : invalidCommands) {
            BizException exception = assertThrows(
                    BizException.class,
                    () -> publisher.publish(invalidCommand)
            );
            assertEquals(ErrorCode.INVALID_PARAM.getCode(), exception.getCode());
        }

        verifyNoInteractions(rabbitTemplate, challengeStore);
    }

    private EmailOtpDispatchCommand command(String challengeId) {
        return new EmailOtpDispatchCommand(
                challengeId,
                "student@example.edu",
                EmailOtpScene.LOGIN,
                "123456",
                Instant.now().plusSeconds(300),
                "trace-1",
                false
        );
    }
}
