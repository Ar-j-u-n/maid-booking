package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Who may call what is declared on every controller ({@link Access}) and enforced on the handler Spring routes
 * to. These tests run a real server (real Tomcat path handling), because the bugs they guard against live in the
 * gap between how a security check and the router read a URL.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "auth.enforce=true")
class AccessRulesTest {

    @LocalServerPort
    int port;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    private final HttpClient http = HttpClient.newHttpClient();

    private int status(String rawPath) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + rawPath)).GET().build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void everyApiEndpointDeclaresWhoMayCallIt() {
        List<String> missing = new ArrayList<>();
        mappings.getHandlerMethods().forEach((info, method) -> {
            boolean api = info.getPatternValues().stream().anyMatch(p -> p.startsWith("/api/"));
            if (api && !hasRule(method)) {
                missing.add(info + " -> " + method.getShortLogMessage());
            }
        });
        assertThat(missing).as("add @Access to these handlers").isEmpty();
    }

    private static boolean hasRule(HandlerMethod method) {
        return method.hasMethodAnnotation(Access.class) || method.getBeanType().isAnnotationPresent(Access.class);
    }

    @Test
    void privateDataNeedsSignInHoweverThePathIsSpelt() throws Exception {
        // Each of these returned every booking without a token before access moved onto the handler.
        assertThat(status("/api/v1/admin/bookings")).isEqualTo(401);
        assertThat(status("/api/v1/%61dmin/bookings")).isEqualTo(401);
        assertThat(status("/api/v1/admin;x=1/bookings")).isEqualTo(400);
        assertThat(status("/api/v1/bookings;x")).isEqualTo(400);
        assertThat(status("/api/v1/bookings")).isEqualTo(401);
        assertThat(status("/api/v1/partners/pro-asha/jobs")).isEqualTo(401);
        assertThat(status("/api/v1/wallet")).isEqualTo(401);
    }

    @Test
    void publicScreensStayOpen() throws Exception {
        assertThat(status("/api/v1/cities")).isEqualTo(200);
        assertThat(status("/api/v1/app/bootstrap?app=customer")).isEqualTo(200);
        assertThat(status("/api/v1/catalogue?city=bengaluru")).isEqualTo(200);
        assertThat(status("/api/v1/maids")).isEqualTo(200);
    }

    @Test
    void ambiguousPathsAreRecognised() {
        assertThat(StrictPathFilter.isAmbiguous("/api/v1/admin;x=1/bookings")).isTrue();
        assertThat(StrictPathFilter.isAmbiguous("/api/v1/admin%2Fbookings")).isTrue();
        assertThat(StrictPathFilter.isAmbiguous("/api/v1//admin")).isTrue();
        assertThat(StrictPathFilter.isAmbiguous("/api/v1/x/../admin")).isTrue();
        assertThat(StrictPathFilter.isAmbiguous("/media/task_fridge.jpg")).isFalse();
        assertThat(StrictPathFilter.isAmbiguous("/api/v1/bookings/61e73398-58ce-43ff/payments")).isFalse();
    }
}
