package com.campus.contest.common;

import com.campus.contest.common.trace.ClientIpResolver;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ClientIpResolverTest {

    @Test
    void ignoresRealIpHeaderWhenProxyHeadersAreNotTrusted() {
        MockHttpServletRequest request = requestWithHeaders("203.0.113.7");

        assertThat(new ClientIpResolver(false).resolve(request)).isEqualTo("10.0.0.2");
    }

    @Test
    void usesRealIpHeaderWhenProxyHeadersAreTrusted() {
        MockHttpServletRequest request = requestWithHeaders("203.0.113.7");

        assertThat(new ClientIpResolver(true).resolve(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void fallsBackToRemoteAddressWhenRealIpHeaderIsInvalid() {
        MockHttpServletRequest request = requestWithHeaders("203.0.113.7, 10.0.0.1");

        assertThat(new ClientIpResolver(true).resolve(request)).isEqualTo("10.0.0.2");
    }

    @Test
    void returnsNullForMissingRequest() {
        assertThat(new ClientIpResolver(true).resolve(null)).isNull();
    }

    private MockHttpServletRequest requestWithHeaders(String realIp) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.2");
        request.addHeader("X-Real-IP", realIp);
        return request;
    }
}
