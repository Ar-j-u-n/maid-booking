package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.api.ClientAddress;
import com.example.maidbooking.api.RateLimitInterceptor;
import com.example.maidbooking.application.port.RateLimiter;
import com.example.maidbooking.infrastructure.ratelimit.InMemoryRateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Rate limits on the API ({@code rate-limit.*} in application.yml): per client address before sign-in is checked,
 * per account after it. {@code rate-limit.enabled: false} turns them off (the tests do; their own test turns them on).
 */
@Configuration
@ConditionalOnProperty(name = "rate-limit.enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(RateLimitConfig.Settings.class)
public class RateLimitConfig implements WebMvcConfigurer {

    /**
     * @param trustedProxies addresses of proxies in front of the server whose {@code X-Forwarded-For} is believed
     * @param maxKeys        most clients tracked at once (memory bound)
     * @param rules          checked in order; a request counts against the first whose paths match
     */
    @ConfigurationProperties(prefix = "rate-limit")
    public record Settings(List<String> trustedProxies, Integer maxKeys, List<RuleSettings> rules) {
        public Settings {
            trustedProxies = trustedProxies == null ? List.of() : trustedProxies;
            maxKeys = maxKeys == null ? 100_000 : maxKeys;
            rules = rules == null ? List.of() : rules;
        }
    }

    /** {@code per-address}/{@code per-account} requests per {@code window}; 0 or absent: no limit of that kind. */
    public record RuleSettings(String name, List<String> paths, Integer perAddress, Integer perAccount,
                               Duration window) {
        RateLimitInterceptor.Rule toRule() {
            Duration over = window == null ? Duration.ofMinutes(1) : window;
            return new RateLimitInterceptor.Rule(name, paths == null ? List.of() : paths,
                    limit(perAddress, over), limit(perAccount, over));
        }

        private static RateLimiter.Limit limit(Integer requests, Duration window) {
            return requests == null || requests <= 0 ? null : new RateLimiter.Limit(requests, window);
        }
    }

    private final Settings settings;
    private final RateLimiter limiter;

    /**
     * @param shared a {@link RateLimiter} bean, if one is declared (a shared store, to limit across servers);
     *               otherwise counts are kept in this server's memory, on the real clock
     */
    public RateLimitConfig(Settings settings, ObjectProvider<RateLimiter> shared) {
        this.settings = settings;
        this.limiter = shared.getIfAvailable(() -> new InMemoryRateLimiter(Clock.systemUTC(), settings.maxKeys()));
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        List<RateLimitInterceptor.Rule> rules = settings.rules().stream().map(RuleSettings::toRule).toList();
        ClientAddress addresses = new ClientAddress(new HashSet<>(settings.trustedProxies()));
        // Before the sign-in check (AuthInterceptor, order 0): a flood is refused before any token is checked.
        registry.addInterceptor(new RateLimitInterceptor(RateLimitInterceptor.Scope.ADDRESS, limiter, addresses, rules))
                .addPathPatterns("/api/**").order(-100);
        // After it: the signed-in account is known.
        registry.addInterceptor(new RateLimitInterceptor(RateLimitInterceptor.Scope.ACCOUNT, limiter, addresses, rules))
                .addPathPatterns("/api/**").order(100);
    }
}
