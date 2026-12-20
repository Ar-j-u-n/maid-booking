package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.AppVersionService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Which builds of the apps are current and which must update; see {@link AppVersionsProperties}. */
@Configuration
@EnableConfigurationProperties(AppVersionsProperties.class)
public class AppVersionsConfig {

    @Bean
    public AppVersionService appVersionService(AppVersionsProperties properties) {
        return new AppVersionService(properties.releases());
    }
}
