package com.campus.contest.common.log;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OperationLogAspectTest {

    private OperationLogRecorder recorder;
    private OperationLogAspect aspect;
    private ProceedingJoinPoint joinPoint;
    private OperationLog annotation;

    @BeforeEach
    void setUp() throws Exception {
        recorder = mock(OperationLogRecorder.class);
        aspect = new OperationLogAspect(recorder);
        joinPoint = mock(ProceedingJoinPoint.class);
        Signature signature = mock(Signature.class);
        when(signature.getName()).thenReturn("execute");
        when(joinPoint.getSignature()).thenReturn(signature);
        when(joinPoint.getArgs()).thenReturn(new Object[]{"argument"});
        annotation = SampleController.class
                .getMethod("execute")
                .getAnnotation(OperationLog.class);
    }

    @Test
    void returnsBusinessResultAndRecordsInvocation() throws Throwable {
        when(joinPoint.proceed()).thenReturn("business-result");

        Object result = aspect.around(joinPoint, annotation);

        assertThat(result).isEqualTo("business-result");
        ArgumentCaptor<OperationLogRecorder.Invocation> captor =
                ArgumentCaptor.forClass(OperationLogRecorder.Invocation.class);
        verify(recorder).record(captor.capture());
        OperationLogRecorder.Invocation invocation = captor.getValue();
        assertThat(invocation.module()).isEqualTo("TEST");
        assertThat(invocation.operation()).isEqualTo("DEMO");
        assertThat(invocation.persistDb()).isTrue();
        assertThat(invocation.methodName()).isEqualTo("execute");
        assertThat(invocation.result()).isEqualTo("business-result");
        assertThat(invocation.failure()).isNull();
    }

    @Test
    void loggingFailureDoesNotChangeBusinessResult() throws Throwable {
        when(joinPoint.proceed()).thenReturn("business-result");
        doThrow(new RuntimeException("logging failed")).when(recorder).record(any());

        assertThat(aspect.around(joinPoint, annotation)).isEqualTo("business-result");
    }

    @Test
    void loggingFailureNeverMasksOriginalBusinessException() throws Throwable {
        IllegalStateException businessFailure = new IllegalStateException("business failed");
        when(joinPoint.proceed()).thenThrow(businessFailure);
        doThrow(new RuntimeException("logging failed")).when(recorder).record(any());

        assertThatThrownBy(() -> aspect.around(joinPoint, annotation))
                .isSameAs(businessFailure);
    }

    @Test
    void springProxyInterceptsAnnotatedMethod() {
        OperationLogRecorder proxyRecorder = mock(OperationLogRecorder.class);
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(new SampleController());
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAspect(new OperationLogAspect(proxyRecorder));
        SampleController proxy = proxyFactory.getProxy();

        assertThat(proxy.execute()).isEqualTo("proxy-result");
        verify(proxyRecorder).record(any(OperationLogRecorder.Invocation.class));
    }

    static class SampleController {

        @OperationLog(module = "TEST", operation = "DEMO", persistDb = true)
        public Object execute() {
            return "proxy-result";
        }
    }
}
