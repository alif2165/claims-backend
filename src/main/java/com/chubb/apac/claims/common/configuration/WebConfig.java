package com.chubb.apac.claims.common.configuration;

import com.chubb.apac.claims.common.ActorArgumentResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.web.config.EnableSpringDataWebSupport;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * Web wiring: the Actor resolver, page serialisation as a stable DTO (content + page metadata,
 * not Spring's internal PageImpl), and CORS so a browser app on another origin can call the API.
 */
@Configuration
@EnableSpringDataWebSupport(pageSerializationMode = EnableSpringDataWebSupport.PageSerializationMode.VIA_DTO)
public class WebConfig implements WebMvcConfigurer {

    private final String[] allowedOrigins;

    public WebConfig(@Value("${claims.cors.allowed-origins}") String[] allowedOrigins) {
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new ActorArgumentResolver());
    }

    /**
     * Only the configured front-end origins; the identity headers must be allowed explicitly or the
     * browser's preflight fails. No cookies are used, so credentials stay off.
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "OPTIONS")
                .allowedHeaders("Content-Type", ActorArgumentResolver.ACTOR_ID_HEADER,
                        ActorArgumentResolver.ACTOR_ROLE_HEADER)
                .exposedHeaders("Location")
                .maxAge(3600);
    }
}
