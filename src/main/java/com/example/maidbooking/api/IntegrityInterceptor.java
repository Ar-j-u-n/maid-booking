package com.example.maidbooking.api;

import com.example.maidbooking.application.IntegrityGuard;
import com.example.maidbooking.application.Principal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Runs the {@link IntegrityGuard} for handlers marked {@link Integrity}, after {@link AuthInterceptor} (so who is
 * signed in is known) and before the handler (so a refusal changes nothing). A refusal is 403
 * {@code DEVICE_CHECK_FAILED}, as a problem+json like every other error.
 */
@Component
public class IntegrityInterceptor implements HandlerInterceptor {

    private final IntegrityGuard guard;

    public IntegrityInterceptor(IntegrityGuard guard) {
        this.guard = guard;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod method) {
            Integrity integrity = method.getMethodAnnotation(Integrity.class);
            if (integrity != null) {
                guard.check(integrity.value(), (Principal) request.getAttribute(AuthInterceptor.PRINCIPAL),
                        ClientInfoFilter.of(request), request.getHeader(ClientInfoFilter.ATTESTATION));
            }
        }
        return true;
    }
}
