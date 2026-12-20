package com.example.maidbooking.infrastructure.push;

import com.example.maidbooking.application.port.PushSender;
import com.example.maidbooking.domain.push.Device;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.PrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * iOS pushes through the Apple Push Notification service (HTTP/2), as background pushes
 * ({@code content-available}) carrying {@code type} and {@code id}, so the app wakes, reads what changed and shows its
 * own notification.
 *
 * <p>Authenticates with a token key (.p8) from the Apple developer account: an ES256 JWT naming the team and key,
 * renewed every 50 minutes (Apple accepts one for up to an hour and refuses renewals more often than every 20).
 */
public final class ApnsPushSender implements PushSender {

    public static final String PRODUCTION = "https://api.push.apple.com";
    public static final String SANDBOX = "https://api.sandbox.push.apple.com";
    private static final Logger log = LoggerFactory.getLogger(ApnsPushSender.class);

    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http;
    private final Clock clock;
    private final String apiBase;
    private final String teamId;
    private final String keyId;
    private final String bundleId;
    private final PrivateKey key;
    private String jwt;
    private Instant jwtRenew = Instant.MIN;

    /**
     * @param keyPem   the .p8 key file's contents
     * @param apiBase  {@link #PRODUCTION} or {@link #SANDBOX} (development builds), another address in tests
     * @param bundleId the app's bundle id (the push topic)
     */
    public ApnsPushSender(String teamId, String keyId, String keyPem, String bundleId, String apiBase,
                          HttpClient http, Clock clock) {
        this.teamId = teamId;
        this.keyId = keyId;
        this.bundleId = bundleId;
        this.apiBase = apiBase.replaceAll("/$", "");
        this.http = http;
        this.clock = clock;
        this.key = Jwt.privateKey(keyPem, "EC");
    }

    @Override
    public synchronized Result send(Device device, Message message) {
        ObjectNode body = json.createObjectNode();
        body.putObject("aps").put("content-available", 1);
        body.put("type", message.type()).put("id", message.id());
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(apiBase + "/3/device/"
                            + device.token()))
                    .timeout(Duration.ofSeconds(10))
                    .header("authorization", "bearer " + jwt())
                    .header("apns-topic", bundleId)
                    .header("apns-push-type", "background")
                    .header("apns-priority", "5")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                return Result.SENT;
            }
            if (response.statusCode() == 410 || response.body().contains("BadDeviceToken")
                    || response.body().contains("Unregistered")) {
                return Result.GONE;
            }
            if (response.statusCode() == 403) {
                jwtRenew = Instant.MIN;
            }
            log.warn("APNs refused a push to {}: {} {}", device.shortToken(), response.statusCode(), response.body());
            return Result.FAILED;
        } catch (IOException | RuntimeException e) {
            log.warn("APNs push to {} failed", device.shortToken(), e);
            return Result.FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.FAILED;
        }
    }

    private String jwt() {
        Instant now = clock.instant();
        if (jwt == null || !now.isBefore(jwtRenew)) {
            String header = json.createObjectNode().put("alg", "ES256").put("kid", keyId).toString();
            String claims = json.createObjectNode().put("iss", teamId).put("iat", now.getEpochSecond()).toString();
            jwt = Jwt.es256(header, claims, key);
            jwtRenew = now.plus(Duration.ofMinutes(50));
        }
        return jwt;
    }
}
