package com.example.maidbooking.infrastructure.push;

import com.example.maidbooking.application.port.PushSender;
import com.example.maidbooking.domain.push.Device;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Android pushes through Firebase Cloud Messaging's HTTP v1 API, as data messages ({@code type} and {@code id}) at
 * high priority, so the app wakes, reads what changed and shows its own notification.
 *
 * <p>Signs in as the Firebase project's service account: a JWT signed with its private key is exchanged for an
 * access token at {@code token_uri}, kept until five minutes before it expires.
 */
public final class FcmPushSender implements PushSender {

    static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    private static final Logger log = LoggerFactory.getLogger(FcmPushSender.class);

    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http;
    private final Clock clock;
    private final String sendUrl;
    private final String clientEmail;
    private final String tokenUri;
    private final PrivateKey key;
    private String accessToken;
    private Instant accessTokenExpires = Instant.MIN;

    /**
     * @param projectId      the Firebase project id
     * @param serviceAccount the service account's JSON key file contents (client_email, private_key, token_uri)
     * @param apiBase        {@code https://fcm.googleapis.com} (another address in tests)
     */
    public FcmPushSender(String projectId, String serviceAccount, String apiBase, HttpClient http, Clock clock) {
        this.http = http;
        this.clock = clock;
        this.sendUrl = apiBase.replaceAll("/$", "") + "/v1/projects/" + projectId + "/messages:send";
        try {
            JsonNode account = json.readTree(serviceAccount);
            this.clientEmail = required(account, "client_email");
            this.tokenUri = required(account, "token_uri");
            this.key = Jwt.privateKey(required(account, "private_key"), "RSA");
        } catch (IOException e) {
            throw new IllegalStateException("The Firebase service account isn't valid JSON", e);
        }
    }

    @Override
    public synchronized Result send(Device device, Message message) {
        try {
            ObjectNode body = json.createObjectNode();
            ObjectNode fcm = body.putObject("message");
            fcm.put("token", device.token());
            fcm.putObject("data").put("type", message.type()).put("id", message.id());
            fcm.putObject("android").put("priority", "HIGH");
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(sendUrl))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + accessToken())
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 == 2) {
                return Result.SENT;
            }
            if (response.statusCode() == 404 || response.body().contains("UNREGISTERED")) {
                return Result.GONE;
            }
            if (response.statusCode() == 401) {
                accessTokenExpires = Instant.MIN;
            }
            log.warn("FCM refused a push to {}: {}", device.shortToken(), response.statusCode());
            return Result.FAILED;
        } catch (IOException | RuntimeException e) {
            log.warn("FCM push to {} failed", device.shortToken(), e);
            return Result.FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.FAILED;
        }
    }

    private String accessToken() throws IOException, InterruptedException {
        Instant now = clock.instant();
        if (accessToken != null && now.isBefore(accessTokenExpires)) {
            return accessToken;
        }
        long iat = now.getEpochSecond();
        ObjectNode claims = json.createObjectNode().put("iss", clientEmail).put("scope", SCOPE).put("aud", tokenUri)
                .put("iat", iat).put("exp", iat + 3600);
        String assertion = Jwt.rs256("{\"alg\":\"RS256\",\"typ\":\"JWT\"}", claims.toString(), key);
        String form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer",
                StandardCharsets.UTF_8) + "&assertion=" + assertion;
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(tokenUri))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IOException("Google refused the service account sign-in: " + response.statusCode());
        }
        JsonNode token = json.readTree(response.body());
        accessToken = required(token, "access_token");
        accessTokenExpires = now.plusSeconds(token.path("expires_in").asLong(3600)).minus(Duration.ofMinutes(5));
        return accessToken;
    }

    private static String required(JsonNode node, String field) {
        String value = node.path(field).asText("");
        if (value.isBlank()) {
            throw new IllegalStateException("Missing " + field);
        }
        return value;
    }
}
