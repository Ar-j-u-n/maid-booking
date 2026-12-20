package com.example.maidbooking.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;

/**
 * Who is calling, by network address, for rate limits. The connection's own address, unless it comes from a proxy
 * named in {@code rate-limit.trusted-proxies}: only then is {@code X-Forwarded-For} believed, read from the right
 * (the entries the trusted proxies added) to the first address that isn't one of them. A client can write anything
 * into that header, so without a trusted proxy in front it is ignored.
 */
public final class ClientAddress {

    private final Set<String> trustedProxies;

    public ClientAddress(Set<String> trustedProxies) {
        this.trustedProxies = Set.copyOf(trustedProxies);
    }

    public String of(HttpServletRequest request) {
        String direct = request.getRemoteAddr();
        if (!trustedProxies.contains(direct)) {
            return direct;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank()) {
            return direct;
        }
        String[] hops = forwarded.split(",");
        for (int i = hops.length - 1; i >= 0; i--) {
            String hop = hops[i].trim();
            if (!hop.isEmpty() && !trustedProxies.contains(hop)) {
                return hop;
            }
        }
        return hops[0].trim().isEmpty() ? direct : hops[0].trim();
    }
}
