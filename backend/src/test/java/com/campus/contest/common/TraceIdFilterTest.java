package com.campus.contest.common;

import com.campus.contest.common.trace.TraceContext;
import com.campus.contest.common.trace.TraceIdFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.http.HttpServletResponse;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class TraceIdFilterTest {

    @AfterEach
    void cleanTrace() {
        TraceContext.clear();
    }

    @Test
    void addsTraceIdToResponseAndClearsContextAfterRequest() throws Exception {
        TraceIdFilter filter = new TraceIdFilter();
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedTraceId = new AtomicReference<>();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> {
            observedTraceId.set(TraceContext.currentTraceId());
            assertThat(((HttpServletResponse) servletResponse).getHeader(TraceContext.HEADER_NAME))
                    .isNotBlank();
        });

        assertThat(TraceContext.currentTraceId()).isNull();
        assertThat(observedTraceId.get()).matches("[0-9a-f]{32}");
        assertThat(response.getHeader(TraceContext.HEADER_NAME)).isEqualTo(observedTraceId.get());
        assertThat(response.getHeader(TraceContext.REQUEST_ID_HEADER_NAME)).isEqualTo(observedTraceId.get());
    }

    @Test
    void ignoresIncomingProxyHeadersWhenTrustIsDisabled() throws Exception {
        String incoming = "proxy_request_1234567890";
        TraceIdFilter filter = new TraceIdFilter(false);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceContext.REQUEST_ID_HEADER_NAME, incoming);
        request.addHeader(TraceContext.HEADER_NAME, "fallback_trace_1234567890");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedTraceId = new AtomicReference<>();

        filter.doFilter(request, response,
                (servletRequest, servletResponse) -> observedTraceId.set(TraceContext.currentTraceId()));

        assertThat(observedTraceId.get()).matches("[0-9a-f]{32}");
        assertThat(observedTraceId.get()).isNotEqualTo(incoming);
        assertThat(response.getHeader(TraceContext.HEADER_NAME)).isEqualTo(observedTraceId.get());
    }

    @Test
    void usesTrustedRequestIdWhenProxyHeadersAreTrusted() throws Exception {
        String incoming = "proxy_request_1234567890";
        TraceIdFilter filter = new TraceIdFilter(true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceContext.REQUEST_ID_HEADER_NAME, incoming);
        request.addHeader(TraceContext.HEADER_NAME, "fallback_trace_1234567890");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedTraceId = new AtomicReference<>();

        filter.doFilter(request, response,
                (servletRequest, servletResponse) -> observedTraceId.set(TraceContext.currentTraceId()));

        assertThat(observedTraceId.get()).isEqualTo(incoming);
        assertThat(response.getHeader(TraceContext.HEADER_NAME)).isEqualTo(incoming);
        assertThat(response.getHeader(TraceContext.REQUEST_ID_HEADER_NAME)).isEqualTo(incoming);
    }

    @Test
    void fallsBackToTraceHeaderWhenTrustedRequestIdIsInvalid() throws Exception {
        String fallback = "fallback_trace_1234567890";
        TraceIdFilter filter = new TraceIdFilter(true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceContext.REQUEST_ID_HEADER_NAME, "bad");
        request.addHeader(TraceContext.HEADER_NAME, fallback);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedTraceId = new AtomicReference<>();

        filter.doFilter(request, response,
                (servletRequest, servletResponse) -> observedTraceId.set(TraceContext.currentTraceId()));

        assertThat(observedTraceId.get()).isEqualTo(fallback);
        assertThat(response.getHeader(TraceContext.HEADER_NAME)).isEqualTo(fallback);
    }

    @Test
    void generatesTraceIdWhenTrustedHeadersAreInvalid() throws Exception {
        TraceIdFilter filter = new TraceIdFilter(true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceContext.REQUEST_ID_HEADER_NAME, "bad");
        request.addHeader(TraceContext.HEADER_NAME, "also-bad");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedTraceId = new AtomicReference<>();

        filter.doFilter(request, response,
                (servletRequest, servletResponse) -> observedTraceId.set(TraceContext.currentTraceId()));

        assertThat(observedTraceId.get()).matches("[0-9a-f]{32}");
        assertThat(response.getHeader(TraceContext.HEADER_NAME)).isEqualTo(observedTraceId.get());
    }
}
