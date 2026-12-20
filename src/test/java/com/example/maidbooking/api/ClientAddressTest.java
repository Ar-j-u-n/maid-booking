package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** X-Forwarded-For is believed only from a trusted proxy, and only the part the trusted proxies added. */
class ClientAddressTest {

    private static MockHttpServletRequest from(String address, String forwarded) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(address);
        if (forwarded != null) {
            request.addHeader("X-Forwarded-For", forwarded);
        }
        return request;
    }

    @Test
    void withoutATrustedProxyTheConnectionsOwnAddressCounts() {
        ClientAddress addresses = new ClientAddress(Set.of());
        assertThat(addresses.of(from("198.51.100.7", "203.0.113.1"))).isEqualTo("198.51.100.7");
    }

    @Test
    void behindTrustedProxiesTheFirstAddressTheyDidNotAddCounts() {
        ClientAddress addresses = new ClientAddress(Set.of("10.0.0.1", "10.0.0.2"));
        // The client wrote "1.2.3.4" itself; the proxies added 203.0.113.9 (the real client) and 10.0.0.2.
        assertThat(addresses.of(from("10.0.0.1", "1.2.3.4, 203.0.113.9, 10.0.0.2"))).isEqualTo("203.0.113.9");
        assertThat(addresses.of(from("10.0.0.1", null))).isEqualTo("10.0.0.1");
        assertThat(addresses.of(from("198.51.100.7", "203.0.113.9"))).isEqualTo("198.51.100.7");
    }
}
