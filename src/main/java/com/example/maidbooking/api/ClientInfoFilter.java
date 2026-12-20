package com.example.maidbooking.api;

import com.example.maidbooking.domain.account.ClientInfo;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Reads what the app says about itself and the phone (the {@code X-Client-*} and {@code X-Install-Id} headers) into a
 * cleaned {@link ClientInfo} for every request, and makes it available two ways:
 * <ul>
 *   <li>as the request attribute {@link #CLIENT}, for handlers ({@code @RequestAttribute(ClientInfoFilter.CLIENT)})
 *       and the sign-in check, which records it on the session;</li>
 *   <li>in the logging MDC ({@link #MDC_KEYS}) for as long as the request runs, so every log line it writes says
 *       which app, version, platform, phone and install it came from ({@code logging.pattern.level}).</li>
 * </ul>
 * Missing or malformed headers are fine: the request goes on as {@link ClientInfo#UNKNOWN} (older apps, web pages,
 * curl). The attestation header ({@link #ATTESTATION}) is not read here and never logged.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1) // just after StrictPathFilter, before anything that logs
public class ClientInfoFilter extends OncePerRequestFilter {

    /** The request attribute holding this request's {@link ClientInfo}; never null once the filter has run. */
    public static final String CLIENT = "clientInfo";

    public static final String APP = "X-Client-App";
    public static final String VERSION = "X-Client-Version";
    public static final String BUILD = "X-Client-Build";
    public static final String PLATFORM = "X-Client-Platform";
    public static final String OS = "X-Client-OS";
    public static final String DEVICE = "X-Client-Device";
    public static final String LOCALE = "X-Client-Locale";
    public static final String TIME_ZONE = "X-Client-TimeZone";
    public static final String INSTALL_ID = "X-Install-Id";
    /** The platform's attestation token on sensitive calls; read by {@link IntegrityInterceptor} and sign-in only. */
    public static final String ATTESTATION = "X-Device-Attestation";

    /** The MDC keys this filter sets, in the order the log pattern shows them. */
    static final String[] MDC_KEYS = {"app", "appVersion", "platform", "device", "installId"};

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        ClientInfo client = read(request);
        request.setAttribute(CLIENT, client);
        mdc(client).forEach(MDC::put);
        try {
            chain.doFilter(request, response);
        } finally {
            for (String key : MDC_KEYS) {
                MDC.remove(key);
            }
        }
    }

    /** This request's {@link ClientInfo}: the filter's reading, or read now if the filter didn't run (a unit test). */
    public static ClientInfo of(HttpServletRequest request) {
        return request.getAttribute(CLIENT) instanceof ClientInfo client ? client : read(request);
    }

    /** The request's {@link ClientInfo}, cleaned. */
    static ClientInfo read(HttpServletRequest request) {
        return ClientInfo.of(request.getHeader(APP), request.getHeader(VERSION), request.getHeader(BUILD),
                request.getHeader(PLATFORM), request.getHeader(OS), request.getHeader(DEVICE),
                request.getHeader(LOCALE), request.getHeader(TIME_ZONE), request.getHeader(INSTALL_ID));
    }

    /** The log context for {@code client}: empty when it said nothing, so a log line shows only dashes. */
    static Map<String, String> mdc(ClientInfo client) {
        if (!client.isKnown()) {
            return Map.of();
        }
        String version = client.version() == null ? "?" : client.version();
        String platform = client.platform() == null ? "?" : client.platform();
        return Map.of(
                "app", client.app(),
                "appVersion", client.build() == null ? version : version + "+" + client.build(),
                "platform", client.os() == null ? platform : platform + " " + client.os(),
                "device", client.device() == null ? "?" : client.device(),
                "installId", client.installId());
    }
}
