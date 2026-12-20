package com.example.maidbooking.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Refuses (400) request paths that can be read two ways: {@code ;} parameters, encoded slashes, backslashes,
 * dots or percent signs, and empty or dot segments. None of our URLs need them, and each is a known way to make
 * a security check and the router disagree about which endpoint was asked for. Access is decided on the chosen
 * handler anyway ({@link Access}); this closes the door earlier, the way Spring Security's strict firewall does.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class StrictPathFilter extends OncePerRequestFilter {

    private static final List<String> REFUSED = List.of(
            ";", "%3b", "%2f", "%5c", "%2e", "%25", "\\", "//", "/./", "/../");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (isAmbiguous(uri)) {
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.getWriter().write("{\"status\":400,\"title\":\"Bad Request\",\"code\":\"BAD_PATH\","
                    + "\"detail\":\"This address isn't allowed. Remove ';', '%' escapes and empty or dot parts.\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    static boolean isAmbiguous(String uri) {
        if (uri == null) {
            return false;
        }
        String lower = uri.toLowerCase(Locale.ROOT);
        return REFUSED.stream().anyMatch(lower::contains) || lower.endsWith("/.") || lower.endsWith("/..");
    }
}
