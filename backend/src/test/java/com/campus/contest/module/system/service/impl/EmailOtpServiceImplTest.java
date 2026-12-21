package com.campus.contest.module.system.service.impl;

import com.campus.contest.common.BizException;
import com.campus.contest.module.system.dto.EmailVerificationCodeRequest;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.enums.EmailOtpScene;
import com.campus.contest.module.system.messaging.EmailOtpDispatchCommand;
import com.campus.contest.module.system.messaging.EmailOtpPublisher;
import com.campus.contest.module.system.service.AuthUserLookupService;
import com.campus.contest.module.system.service.CaptchaService;
import com.campus.contest.module.system.service.VerificationRateLimiter;
import com.campus.contest.module.system.service.VerificationTokens;
import com.campus.contest.module.system.vo.EmailVerificationChallengeVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 邮件 OTP 挑战生成、哈希存储、场景隔离、验证和回滚。
 *
 * <p>验证方式：JUnit 5 + Mockito，覆盖对应业务规则、边界条件与异常分支。</p>
 */
class EmailOtpServiceImplTest {

    private RedisEmailOtpChallengeStore challengeStore;
    private AuthUserLookupService userLookupService;
    private EmailOtpPublisher publisher;
    private EmailOtpServiceImpl service;

    @BeforeEach
    void setUp() {
        challengeStore = mock(RedisEmailOtpChallengeStore.class);
        userLookupService = mock(AuthUserLookupService.class);
        publisher = mock(EmailOtpPublisher.class);
        service = new EmailOtpServiceImpl(
                challengeStore,
                mock(VerificationRateLimiter.class),
                userLookupService,
                mock(CaptchaService.class),
                publisher
        );
    }

    @Test
    void verifyDelegatesToChallengeStore() {
        service.verify("challenge-1", "Student@Example.edu", "123456", EmailOtpScene.REGISTER);

        verify(challengeStore).verifyAndConsume(
                eq("challenge-1"),
                eq("student@example.edu"),
                eq(VerificationTokens.sha256Hex("123456")),
                eq(EmailOtpScene.REGISTER)
        );
    }

    @Test
    void verifyRejectsSceneIsolation() {
        doThrow(new BizException(10001, "邮箱验证码不正确或已失效"))
                .when(challengeStore)
                .verifyAndConsume(any(), any(), any(), any());

        BizException exception = assertThrows(
                BizException.class,
                () -> service.verify("challenge-2", "student@example.edu", "123456", EmailOtpScene.REGISTER)
        );
        assertEquals(10001, exception.getCode());
    }

    @Test
    void verifyExhaustedThrowsRateLimited() {
        doThrow(new BizException(40001, "邮箱验证码错误次数过多，请重新获取"))
                .when(challengeStore)
                .verifyAndConsume(any(), any(), any(), any());

        BizException exception = assertThrows(
                BizException.class,
                () -> service.verify("challenge-3", "student@example.edu", "123456", EmailOtpScene.REGISTER)
        );
        assertEquals(40001, exception.getCode());
    }

    @Test
    void sendSkipsMailForUnknownLoginEmail() {
        when(userLookupService.findByEmail("nobody@example.edu")).thenReturn(Optional.empty());

        EmailVerificationChallengeVO challenge = service.send(request(EmailOtpScene.LOGIN), "127.0.0.1");

        assertNotNull(challenge.challengeId());
        assertFalse(challenge.challengeId().isBlank());
        verify(publisher, never()).publish(any());
    }

    @Test
    void sendSkipsMailForResetPasswordScene() {
        when(userLookupService.findByEmail("student@example.edu")).thenReturn(Optional.of(activeUser()));

        EmailVerificationChallengeVO challenge = service.send(request(EmailOtpScene.RESET_PASSWORD), "127.0.0.1");

        assertNotNull(challenge.challengeId());
        verify(publisher, never()).publish(any());
    }

    @Test
    void sendSkipsMailWhenRegisterEmailTaken() {
        when(userLookupService.findByEmail("student@example.edu")).thenReturn(Optional.of(activeUser()));

        EmailVerificationChallengeVO challenge = service.send(request(EmailOtpScene.REGISTER), "127.0.0.1");

        assertNotNull(challenge.challengeId());
        verify(publisher, never()).publish(any());
    }

    @Test
    void sendPublishesCommandForActiveLoginEmail() {
        when(userLookupService.findByEmail("student@example.edu")).thenReturn(Optional.of(activeUser()));
        Instant expiresAt = Instant.now().plusSeconds(300);
        when(challengeStore.createOrReplace(any(), any(), any(), any()))
                .thenReturn(new RedisEmailOtpChallengeStore.CreatedChallenge(
                        "challenge-1",
                        expiresAt
                ));

        EmailVerificationChallengeVO challenge = service.send(request(EmailOtpScene.LOGIN), "127.0.0.1");

        assertEquals("challenge-1", challenge.challengeId());
        ArgumentCaptor<EmailOtpDispatchCommand> captor =
                ArgumentCaptor.forClass(EmailOtpDispatchCommand.class);
        verify(publisher).publish(captor.capture());
        EmailOtpDispatchCommand command = captor.getValue();
        assertEquals("challenge-1", command.challengeId());
        assertEquals("student@example.edu", command.email());
        assertEquals(EmailOtpScene.LOGIN, command.scene());
        assertTrue(command.otpCode().matches("^[0-9]{6}$"));
        assertEquals(expiresAt, command.expiresAt());
        assertFalse(command.traceId().isBlank());
        assertFalse(command.suppress());
        verify(challengeStore).createOrReplace(
                eq("student@example.edu"),
                eq(EmailOtpScene.LOGIN),
                eq(VerificationTokens.sha256Hex(command.otpCode())),
                any(Duration.class)
        );
    }

    @Test
    void publisherFailurePropagatesWithoutSecondRollback() {
        when(userLookupService.findByEmail("student@example.edu")).thenReturn(Optional.of(activeUser()));
        when(challengeStore.createOrReplace(any(), any(), any(), any()))
                .thenReturn(new RedisEmailOtpChallengeStore.CreatedChallenge(
                        "challenge-2",
                        Instant.now().plusSeconds(300)
                ));
        doThrow(new BizException(50003, "认证或幂等依赖暂不可用"))
                .when(publisher)
                .publish(any());

        BizException exception = assertThrows(
                BizException.class,
                () -> service.send(request(EmailOtpScene.LOGIN), "127.0.0.1")
        );

        assertEquals(50003, exception.getCode());
        verify(challengeStore, never()).rollbackFailedDispatch(any(), any(), any());
    }

    private EmailVerificationCodeRequest request(EmailOtpScene scene) {
        EmailVerificationCodeRequest request = new EmailVerificationCodeRequest();
        request.setEmail("student@example.edu");
        request.setScene(scene);
        request.setCaptchaId("captcha-1");
        request.setCaptchaCode("ABCD");
        return request;
    }

    private SysUserDO activeUser() {
        SysUserDO user = new SysUserDO();
        user.setId(1L);
        user.setUsername("student");
        user.setEmail("student@example.edu");
        user.setStatus(1);
        return user;
    }
}
