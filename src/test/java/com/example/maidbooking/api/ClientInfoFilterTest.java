package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.account.ClientInfo;
import jakarta.servlet.FilterChain;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Every request's app and phone, cleaned, for handlers and for each log line written while it runs. */
class ClientInfoFilterTest {

    private static final String INSTALL = "0b5c3b1e-7a52-4c8e-9f0a-2d6e8c4b1a37";

    private final ClientInfoFilter filter = new ClientInfoFilter();

    private static MockHttpServletRequest fromAPhone() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/me");
        request.addHeader(ClientInfoFilter.APP, "partner");
        request.addHeader(ClientInfoFilter.VERSION, "1.2");
        request.addHeader(ClientInfoFilter.BUILD, "7");
        request.addHeader(ClientInfoFilter.PLATFORM, "android");
        request.addHeader(ClientInfoFilter.OS, "15");
        request.addHeader(ClientInfoFilter.DEVICE, "samsung SM-S911B\nINFO forged");
        request.addHeader(ClientInfoFilter.LOCALE, "en-IN");
        request.addHeader(ClientInfoFilter.TIME_ZONE, "Asia/Kolkata");
        request.addHeader(ClientInfoFilter.INSTALL_ID, INSTALL);
        request.addHeader(ClientInfoFilter.ATTESTATION, "attestation-token-never-logged");
        return request;
    }

    /** Runs the filter, keeping what the MDC and the request attribute held while the chain ran. */
    private Map<String, Object> during(MockHttpServletRequest request) throws Exception {
        Map<String, Object> seen = new HashMap<>();
        FilterChain chain = (req, res) -> {
            Map<String, String> mdc = MDC.getCopyOfContextMap();
            seen.put("mdc", mdc == null ? Map.of() : mdc);
            seen.put("client", req.getAttribute(ClientInfoFilter.CLIENT));
        };
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        return seen;
    }

    @Test
    void theLogContextNamesTheAppVersionPlatformPhoneAndInstallThenIsCleared() throws Exception {
        Map<String, Object> seen = during(fromAPhone());

        assertThat(seen.get("mdc")).isEqualTo(Map.of("app", "partner", "appVersion", "1.2+7",
                "platform", "android 15", "device", "samsung SM-S911BINFO forged", "installId", INSTALL));
        assertThat(seen.get("mdc").toString()).doesNotContain("attestation-token");
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    void handlersGetTheCleanedClientInfo() throws Exception {
        ClientInfo client = (ClientInfo) during(fromAPhone()).get("client");

        assertThat(client.app()).isEqualTo("partner");
        assertThat(client.build()).isEqualTo(7);
        assertThat(client.device()).doesNotContain("\n");
    }

    @Test
    void aRequestThatSaysNothingGoesOnUnknownWithAnEmptyLogContext() throws Exception {
        Map<String, Object> seen = during(new MockHttpServletRequest("GET", "/api/v1/catalogue"));

        assertThat(seen.get("client")).isEqualTo(ClientInfo.UNKNOWN);
        assertThat(seen.get("mdc")).isEqualTo(Map.of());
    }
}
