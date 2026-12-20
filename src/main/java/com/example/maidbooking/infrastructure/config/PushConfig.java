package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.DeviceService;
import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.application.PushNotifier;
import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.DeviceRepository;
import com.example.maidbooking.application.port.PushSender;
import com.example.maidbooking.application.port.SessionRepository;
import com.example.maidbooking.domain.push.DevicePlatform;
import com.example.maidbooking.infrastructure.persistence.InMemoryDeviceRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcDeviceRepository;
import com.example.maidbooking.infrastructure.push.ApnsPushSender;
import com.example.maidbooking.infrastructure.push.FcmPushSender;
import com.example.maidbooking.infrastructure.push.PlatformPushSender;
import com.example.maidbooking.infrastructure.push.SimulatedPushSender;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Push notifications ({@code push.*} in application.yml). Each platform uses its real service once its credentials
 * are set, and the simulated sender (the log) until then:
 * <ul>
 *   <li>Android: {@code push.fcm.project-id} and {@code push.fcm.service-account-file} (the Firebase project's
 *       service account key, JSON).</li>
 *   <li>iOS: {@code push.apns.team-id}, {@code key-id}, {@code key-file} (the .p8 token key) and {@code bundle-id};
 *       {@code push.apns.sandbox: true} for development builds.</li>
 * </ul>
 * A credential that is set but can't be read stops the server at start, rather than pushes silently going nowhere.
 */
@Configuration
public class PushConfig {

    private static final Logger log = LoggerFactory.getLogger(PushConfig.class);

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "memory", matchIfMissing = true)
    static class Memory {
        @Bean
        DeviceRepository deviceRepository() {
            return new InMemoryDeviceRepository();
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "postgres")
    static class Postgres {
        @Bean
        DeviceRepository deviceRepository(JdbcTemplate jdbc) {
            return new JdbcDeviceRepository(jdbc);
        }
    }

    @Bean
    SimulatedPushSender simulatedPushSender() {
        return new SimulatedPushSender();
    }

    /** The sender everything uses: each platform's own (the simulated one is also a sender, hence primary). */
    @Bean
    @Primary
    PushSender pushSender(SimulatedPushSender simulated, Clock clock,
                          @Value("${push.fcm.project-id:}") String fcmProject,
                          @Value("${push.fcm.service-account-file:}") String fcmAccountFile,
                          @Value("${push.fcm.api-base:https://fcm.googleapis.com}") String fcmApi,
                          @Value("${push.apns.team-id:}") String apnsTeam,
                          @Value("${push.apns.key-id:}") String apnsKeyId,
                          @Value("${push.apns.key-file:}") String apnsKeyFile,
                          @Value("${push.apns.bundle-id:}") String apnsBundle,
                          @Value("${push.apns.sandbox:true}") boolean apnsSandbox) {
        // Push services use the real clock: access tokens expire in real time, whatever clock the tests pin.
        Clock real = Clock.systemUTC();
        PushSender android = simulated;
        if (!fcmProject.isBlank() || !fcmAccountFile.isBlank()) {
            android = new FcmPushSender(require(fcmProject, "push.fcm.project-id"),
                    read(fcmAccountFile, "push.fcm.service-account-file"), fcmApi,
                    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(), real);
        }
        PushSender ios = simulated;
        if (!apnsTeam.isBlank() || !apnsKeyId.isBlank() || !apnsKeyFile.isBlank() || !apnsBundle.isBlank()) {
            ios = new ApnsPushSender(require(apnsTeam, "push.apns.team-id"), require(apnsKeyId, "push.apns.key-id"),
                    read(apnsKeyFile, "push.apns.key-file"), require(apnsBundle, "push.apns.bundle-id"),
                    apnsSandbox ? ApnsPushSender.SANDBOX : ApnsPushSender.PRODUCTION,
                    HttpClient.newBuilder().version(HttpClient.Version.HTTP_2)
                            .connectTimeout(Duration.ofSeconds(5)).build(), real);
        }
        log.info("Push notifications: Android via {}, iOS via {}", android == simulated ? "the log (simulated)" : "FCM",
                ios == simulated ? "the log (simulated)" : "APNs");
        return new PlatformPushSender(Map.of(DevicePlatform.ANDROID, android, DevicePlatform.IOS, ios));
    }

    @Bean
    DeviceService deviceService(DeviceRepository devices, Clock clock) {
        return new DeviceService(devices, clock);
    }

    /** Hears every live update and pushes it to the account's devices. */
    @Bean(destroyMethod = "close")
    PushNotifier pushNotifier(LiveUpdates live, DeviceRepository devices, AccountRepository accounts,
                              SessionRepository sessions, PushSender sender, Clock clock) {
        PushNotifier notifier = new PushNotifier(devices, accounts, sessions, sender, clock);
        live.addSink(notifier);
        return notifier;
    }

    private static String require(String value, String property) {
        if (value.isBlank()) {
            throw new IllegalStateException(property + " is needed to send push notifications");
        }
        return value.trim();
    }

    private static String read(String file, String property) {
        try {
            return Files.readString(Path.of(require(file, property)));
        } catch (IOException e) {
            throw new IllegalStateException("Can't read " + property + " (" + file + ")", e);
        }
    }
}
