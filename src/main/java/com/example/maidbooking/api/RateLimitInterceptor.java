package com.example.maidbooking.api;

import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.port.RateLimiter;
import com.example.maidbooking.domain.shared.RateLimitedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Objects;
import org.springframework.http.server.PathContainer;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Refuses a caller who asks too often: 429 with {@code Retry-After} and the usual problem body. Each request counts
 * against the first {@link Rule} whose paths match, so endpoints added later fall under the catch-all rule without
 * any change here.
 *
 * <p>Two of these run per request: one {@link Scope#ADDRESS} before sign-in is checked (so a flood is refused before
 * any work), one {@link Scope#ACCOUNT} after (a signed-in caller has their own allowance, whichever network they use).
 */
public final class RateLimitInterceptor implements HandlerInterceptor {

    public enum Scope { ADDRESS, ACCOUNT }

    /** Paths and their limits per client address and per signed-in account (null: none). */
    public record Rule(String name, List<String> paths, RateLimiter.Limit perAddress, RateLimiter.Limit perAccount) {
        public Rule {
            Objects.requireNonNull(name, "name");
            paths = List.copyOf(paths);
        }
    }

    private record Compiled(Rule rule, List<PathPattern> patterns) {
        boolean matches(PathContainer path) {
            return patterns.stream().anyMatch(p -> p.matches(path));
        }
    }

    private final Scope scope;
    private final RateLimiter limiter;
    private final ClientAddress addresses;
    private final List<Compiled> rules;

    public RateLimitInterceptor(Scope scope, RateLimiter limiter, ClientAddress addresses, List<Rule> rules) {
        this.scope = scope;
        this.limiter = limiter;
        this.addresses = addresses;
        PathPatternParser parser = new PathPatternParser();
        this.rules = rules.stream()
                .map(rule -> new Compiled(rule, rule.paths().stream().map(parser::parse).toList()))
                .toList();
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equals(request.getMethod())) {
            return true;
        }
        PathContainer path = PathContainer.parsePath(request.getRequestURI());
        Rule rule = rules.stream().filter(c -> c.matches(path)).map(Compiled::rule).findFirst().orElse(null);
        if (rule == null) {
            return true;
        }
        if (scope == Scope.ADDRESS) {
            check("address:" + rule.name() + ":" + addresses.of(request), rule.perAddress());
        } else if (request.getAttribute(AuthInterceptor.PRINCIPAL) instanceof Principal me) {
            check("account:" + rule.name() + ":" + me.accountId(), rule.perAccount());
        }
        return true;
    }

    private void check(String key, RateLimiter.Limit limit) {
        if (limit == null) {
            return;
        }
        RateLimiter.Decision decision = limiter.take(key, limit);
        if (!decision.allowed()) {
            throw new RateLimitedException("Too many requests. Wait a moment and try again", decision.retryAfter());
        }
    }
}
