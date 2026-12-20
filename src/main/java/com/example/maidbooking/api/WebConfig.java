package com.example.maidbooking.api;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor auth;
    private final IntegrityInterceptor integrity;
    private final String adminPortalDir;

    /**
     * @param adminPortalDir the built admin portal (maid-on-demand's {@code admin/build/dist/wasmJs/productionExecutable}),
     *                       served at {@code /admin/}; blank serves nothing there
     */
    public WebConfig(AuthInterceptor auth, IntegrityInterceptor integrity,
                     @Value("${admin.portal-dir:}") String adminPortalDir) {
        this.auth = auth;
        this.integrity = integrity;
        this.adminPortalDir = adminPortalDir == null ? "" : adminPortalDir.trim();
    }

    /** Photos the apps show ({@code /media/task_mopping.jpg}): public, cached for a day. */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/media/**")
                .addResourceLocations("classpath:/static/media/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic());
        if (!adminPortalDir.isEmpty()) {
            String location = "file:" + (adminPortalDir.endsWith("/") ? adminPortalDir : adminPortalDir + "/");
            registry.addResourceHandler("/admin/**").addResourceLocations(location);
        }
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        if (!adminPortalDir.isEmpty()) {
            registry.addRedirectViewController("/admin", "/admin/");
            registry.addViewController("/admin/").setViewName("forward:/admin/index.html");
        }
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // In this order: the integrity check needs to know who is signed in.
        registry.addInterceptor(auth).addPathPatterns("/api/**");
        registry.addInterceptor(integrity).addPathPatterns("/api/**");
    }
}
