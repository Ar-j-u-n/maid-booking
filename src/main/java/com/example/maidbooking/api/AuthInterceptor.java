package com.example.maidbooking.api;

import com.example.maidbooking.application.AdminTeamService;
import com.example.maidbooking.application.AuthService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.domain.admin.AdminRole;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Reads the bearer token on every API request and enforces the {@link Access} rule of the handler Spring chose
 * for it. The rule comes from the controller method (or its class), never from the URL text: a path spelt
 * another way ({@code ;params}, percent-encoding) still lands on the same handler and so gets the same rule. A
 * handler with no rule is refused (fail closed).
 *
 * <ul>
 *   <li>PUBLIC and OPTIONAL let anyone through; OPTIONAL ignores a stale token instead of refusing it, so the
 *       home screen never fails on an old session.</li>
 *   <li>CUSTOMER and PARTNER: that role; admins may also read (GET).</li>
 *   <li>ADMIN always needs an admin's token, even when sign-in is not enforced, and an admin role allowed in the
 *       handler's {@link Area} (reading for GET and HEAD, changing otherwise).</li>
 * </ul>
 * With {@code auth.enforce=false} (only allowed in the dev profile, see {@code AuthConfig}), a request without a
 * token is let through to non-admin handlers; a token that is sent is still checked. Records are matched to their
 * owner in the controllers ({@link Ownership}).
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String PRINCIPAL = "principal";

    private final AuthService auth;
    private final AdminTeamService team;
    private final boolean enforce;

    public AuthInterceptor(AuthService auth, AdminTeamService team, @Value("${auth.enforce:true}") boolean enforce) {
        this.auth = auth;
        this.team = team;
        this.enforce = enforce;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true; // static files and "no such resource": nothing to protect
        }
        Access.Level need = levelOf(method);
        Principal principal = null;
        String header = request.getHeader("Authorization");
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            try {
                principal = auth.authenticate(header.substring(7).trim(), ClientInfoFilter.of(request));
                request.setAttribute(PRINCIPAL, principal);
            } catch (UnauthorizedException e) {
                if (need != Access.Level.OPTIONAL) {
                    throw e;
                }
            }
        }
        switch (need) {
            case PUBLIC, OPTIONAL -> {
                return true;
            }
            case LEGACY -> {
                if (enforce) {
                    throw new ForbiddenException("Sign in with a code: POST /api/v1/auth/code", "USE_CODE_SIGN_IN");
                }
                return true;
            }
            default -> {
                // SIGNED_IN, CUSTOMER, PARTNER, ADMIN below
            }
        }
        if (principal == null) {
            if (enforce || need == Access.Level.ADMIN) {
                throw new UnauthorizedException("Sign in to continue", "SIGN_IN_REQUIRED");
            }
            return true;
        }
        boolean read = "GET".equals(request.getMethod());
        Role role = principal.role();
        boolean allowed = switch (need) {
            case CUSTOMER -> role == Role.CUSTOMER || (role == Role.ADMIN && read);
            case PARTNER -> role == Role.PARTNER || (role == Role.ADMIN && read);
            case ADMIN -> role == Role.ADMIN;
            default -> true; // SIGNED_IN
        };
        if (!allowed) {
            throw new ForbiddenException("Your account can't do this", "WRONG_ROLE");
        }
        if (need == Access.Level.ADMIN) {
            requireArea(method, principal, read || "HEAD".equals(request.getMethod()));
        }
        return true;
    }

    /** The admin's role must be allowed to read (or change) the handler's area. */
    private void requireArea(HandlerMethod method, Principal principal, boolean read) {
        AdminArea area = areaOf(method);
        AdminRole role = team.roleOf(principal.accountId()).orElseThrow(() -> new ForbiddenException(
                "Your admin account has no role yet: ask an owner to give you one", "NO_ADMIN_ROLE"));
        if (read ? !area.canRead(role) : !area.canChange(role)) {
            throw new ForbiddenException("Your role (" + role.label() + ") can't " + (read ? "see" : "change")
                    + " this", "ROLE_NOT_ALLOWED");
        }
    }

    /** The method's area, else its class's, else {@link AdminArea#GENERAL}. */
    static AdminArea areaOf(HandlerMethod method) {
        Area area = method.getMethodAnnotation(Area.class);
        if (area == null) {
            area = method.getBeanType().getAnnotation(Area.class);
        }
        return area == null ? AdminArea.GENERAL : area.value();
    }

    /** The method's rule, else its class's. None is a programming error: refuse rather than guess. */
    static Access.Level levelOf(HandlerMethod method) {
        Access rule = method.getMethodAnnotation(Access.class);
        if (rule == null) {
            rule = method.getBeanType().getAnnotation(Access.class);
        }
        if (rule == null) {
            throw new ForbiddenException("This endpoint has no access rule", "NO_ACCESS_RULE");
        }
        return rule.value();
    }
}
