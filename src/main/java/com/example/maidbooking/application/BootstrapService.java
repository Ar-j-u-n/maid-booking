package com.example.maidbooking.application;

import com.example.maidbooking.application.port.ContentSource;
import com.example.maidbooking.domain.shared.ValidationException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

/**
 * What an app loads first: every word it shows ({@code copy}, from the content files) and its settings (the map,
 * the cart's limits). {@code version} changes whenever either does, so the app can keep the last one it got.
 */
public final class BootstrapService {

    public record Bootstrap(String version, Map<String, Object> copy, Config config) {
    }

    public record Config(MapSettings map, CartService.Limits cart) {
    }

    /** The map under the "Use current location" pin. */
    public record MapSettings(String tileUrl, String attribution, String userAgent, int minZoom, int maxZoom,
                              int defaultZoom, Point fallback) {
    }

    public record Point(double lat, double lng) {
    }

    private final ContentSource content;
    private final MapSettings map;
    private final CartService.Limits cart;

    public BootstrapService(ContentSource content, MapSettings map, CartService.Limits cart) {
        this.content = content;
        this.map = map;
        this.cart = cart;
    }

    /** @param app {@code customer} (the default) or another app with a word list */
    public Bootstrap bootstrap(String app) {
        String name = app == null || app.isBlank() ? "customer" : app.trim().toLowerCase(java.util.Locale.ROOT);
        Map<String, Object> copy = content.copy(name)
                .orElseThrow(() -> ValidationException.field("app", "There is no app called " + name));
        Config config = new Config(map, cart);
        return new Bootstrap(version(copy, config), copy, config);
    }

    private static String version(Map<String, Object> copy, Config config) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((copy + "|" + config).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
