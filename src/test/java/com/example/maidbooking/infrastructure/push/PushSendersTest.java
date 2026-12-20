package com.example.maidbooking.infrastructure.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.application.port.PushSender;
import com.example.maidbooking.domain.push.Device;
import com.example.maidbooking.domain.push.DevicePlatform;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The FCM and APNs senders against a stand-in for each service on this machine: they sign in as the real services
 * expect (a JWT the matching public key verifies), send ids only, and report a token the service no longer knows.
 */
class PushSendersTest {

    private final ObjectMapper json = new ObjectMapper();
    private final Clock clock = Clock.systemUTC();
    private HttpServer server;
    private String base;
    private final List<Map<String, Object>> requests = new ArrayList<>();
    private int sendStatus = 200;
    private String sendBody = "{}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static Device device(DevicePlatform platform, String token) {
        return new Device(token, platform, "acc-1", "session-1", Instant.now());
    }

    private void record(HttpExchange exchange, int status, String body) throws IOException {
        requests.add(Map.of("path", exchange.getRequestURI().getPath(),
                "headers", exchange.getRequestHeaders(),
                "body", new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
        byte[] reply = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, reply.length);
        exchange.getResponseBody().write(reply);
        exchange.close();
    }

    private static boolean verifies(String jwt, PublicKey key, String algorithm) throws Exception {
        String[] parts = jwt.split("\\.");
        Signature signature = Signature.getInstance(algorithm);
        signature.initVerify(key);
        signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        return signature.verify(Base64.getUrlDecoder().decode(parts[2]));
    }

    private JsonNode claims(String jwt) throws IOException {
        return json.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static String pem(byte[] pkcs8) {
        return "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(pkcs8)
                + "\n-----END PRIVATE KEY-----\n";
    }

    @Test
    void fcmSignsInAsTheServiceAccountOnceAndSendsADataMessageWithIdsOnly() throws Exception {
        KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        KeyPair keys = rsa.generateKeyPair();
        AtomicInteger signIns = new AtomicInteger();
        server.createContext("/token", exchange -> {
            signIns.incrementAndGet();
            record(exchange, 200, "{\"access_token\":\"access-1\",\"expires_in\":3600}");
        });
        server.createContext("/v1/projects/maid-demo/messages:send", exchange -> record(exchange, sendStatus, sendBody));
        String account = json.createObjectNode().put("client_email", "push@maid-demo.iam.gserviceaccount.com")
                .put("token_uri", base + "/token").put("private_key", pem(keys.getPrivate().getEncoded())).toString();
        FcmPushSender fcm = new FcmPushSender("maid-demo", account, base, HttpClient.newHttpClient(), clock);
        Device phone = device(DevicePlatform.ANDROID, "fcm-token-1234567890");

        assertThat(fcm.send(phone, new PushSender.Message("booking", "b-1"))).isEqualTo(PushSender.Result.SENT);
        assertThat(fcm.send(phone, new PushSender.Message("booking", "b-2"))).isEqualTo(PushSender.Result.SENT);

        assertThat(signIns).hasValue(1);
        String form = (String) requests.get(0).get("body");
        String assertion = URLDecoder.decode(form.substring(form.indexOf("assertion=") + 10), StandardCharsets.UTF_8);
        assertThat(form).contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer");
        assertThat(verifies(assertion, keys.getPublic(), "SHA256withRSA")).isTrue();
        assertThat(claims(assertion).path("scope").asText()).isEqualTo(FcmPushSender.SCOPE);
        assertThat(claims(assertion).path("iss").asText()).isEqualTo("push@maid-demo.iam.gserviceaccount.com");

        JsonNode sent = json.readTree((String) requests.get(1).get("body"));
        assertThat(sent.at("/message/token").asText()).isEqualTo("fcm-token-1234567890");
        assertThat(sent.at("/message/data")).hasSize(2);
        assertThat(sent.at("/message/data/id").asText()).isEqualTo("b-1");
        @SuppressWarnings("unchecked")
        Map<String, List<String>> sendHeaders = (Map<String, List<String>>) requests.get(1).get("headers");
        assertThat(sendHeaders.get("Authorization")).containsExactly("Bearer access-1");

        sendStatus = 404;
        sendBody = "{\"error\":{\"status\":\"NOT_FOUND\",\"details\":[{\"errorCode\":\"UNREGISTERED\"}]}}";
        assertThat(fcm.send(phone, new PushSender.Message("booking", "b-3"))).isEqualTo(PushSender.Result.GONE);
        sendStatus = 503;
        sendBody = "{}";
        assertThat(fcm.send(phone, new PushSender.Message("booking", "b-4"))).isEqualTo(PushSender.Result.FAILED);
    }

    @Test
    void apnsSendsABackgroundPushSignedWithTheTeamsKey() throws Exception {
        KeyPairGenerator ec = KeyPairGenerator.getInstance("EC");
        ec.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair keys = ec.generateKeyPair();
        server.createContext("/3/device/", exchange -> record(exchange, sendStatus, sendBody));
        ApnsPushSender apns = new ApnsPushSender("TEAM123456", "KEY1234567", pem(keys.getPrivate().getEncoded()),
                "com.maidondemand.app.MaidOnDemand", base, HttpClient.newHttpClient(), clock);
        Device phone = device(DevicePlatform.IOS, "0123456789abcdef0123456789abcdef");

        assertThat(apns.send(phone, new PushSender.Message("booking", "b-1"))).isEqualTo(PushSender.Result.SENT);

        Map<String, Object> request = requests.get(0);
        assertThat(request.get("path")).isEqualTo("/3/device/0123456789abcdef0123456789abcdef");
        @SuppressWarnings("unchecked")
        Map<String, List<String>> headers = (Map<String, List<String>>) request.get("headers");
        assertThat(headers.get("Apns-topic")).containsExactly("com.maidondemand.app.MaidOnDemand");
        assertThat(headers.get("Apns-push-type")).containsExactly("background");
        String jwt = headers.get("Authorization").get(0).substring("bearer ".length());
        assertThat(verifies(jwt, keys.getPublic(), "SHA256withECDSAinP1363Format")).isTrue();
        assertThat(claims(jwt).path("iss").asText()).isEqualTo("TEAM123456");
        JsonNode body = json.readTree((String) request.get("body"));
        assertThat(body.at("/aps/content-available").asInt()).isEqualTo(1);
        assertThat(body.path("id").asText()).isEqualTo("b-1");

        sendStatus = 410;
        sendBody = "{\"reason\":\"Unregistered\"}";
        assertThat(apns.send(phone, new PushSender.Message("booking", "b-2"))).isEqualTo(PushSender.Result.GONE);
    }
}
