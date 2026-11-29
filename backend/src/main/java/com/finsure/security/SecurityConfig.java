package com.finsure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.config.FinsureProperties;
import com.finsure.security.filter.SessionAuthenticationFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.time.Duration;
import java.util.List;

/**
 * Spring Security is used for authorization infrastructure only (filter chain ordering,
 * method security). Authentication comes from {@link SessionAuthenticationFilter}.
 *
 * <p>Explicitly excluded for the initial release, as required: CSRF protection, session
 * fixation protection, JWT/refresh tokens and rate limiting. These are switched off here
 * so that no Spring default adds them indirectly.
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   JdbcTemplate jdbcTemplate,
                                                   ObjectMapper objectMapper,
                                                   JsonSecurityErrorHandlers errorHandlers,
                                                   CommonAuthorizationService authorizationService,
                                                   CorsConfigurationSource corsConfigurationSource) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .anonymous(AbstractHttpConfigurer::disable)
                .rememberMe(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm
                        .sessionCreationPolicy(SessionCreationPolicy.NEVER)
                        .sessionFixation(sf -> sf.none()))
                // The SecurityContext is rebuilt from the session on every request by our filter.
                // Spring Security never reads or writes it to the HTTP session.
                .securityContext(sc -> sc.securityContextRepository(new NullSecurityContextRepository()))
                .cors(c -> c.configurationSource(corsConfigurationSource))
                .exceptionHandling(eh -> eh
                        .authenticationEntryPoint(errorHandlers.entryPoint())
                        .accessDeniedHandler(errorHandlers.accessDeniedHandler()))
                .addFilterBefore(new SessionAuthenticationFilter(jdbcTemplate, objectMapper), AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(SessionAuthenticationFilter.PUBLIC_PATHS.toArray(String[]::new)).permitAll()
                        .requestMatchers("/actuator/**", "/api/v1/platform/**").access((authentication, ctx) ->
                                new AuthorizationDecision(authorizationService.isPlatformAdmin(authentication.get())))
                        .anyRequest().authenticated());
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder(@Value("${finsure.security.bcrypt-strength:12}") int strength) {
        return new BCryptPasswordEncoder(strength);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(FinsureProperties properties) {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        List<String> origins = properties.getCors().getAllowedOrigins();
        if (origins != null && !origins.isEmpty()) {
            CorsConfiguration cors = new CorsConfiguration();
            cors.setAllowedOrigins(origins);
            cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
            cors.setAllowedHeaders(List.of("Content-Type", "X-Organization-Id", "X-Company-Id", "X-Store-Id",
                    "X-Request-Id", "Idempotency-Key"));
            cors.setExposedHeaders(List.of("X-Request-Id"));
            cors.setAllowCredentials(true);
            cors.setMaxAge(Duration.ofHours(1));
            source.registerCorsConfiguration("/api/**", cors);
        }
        return source;
    }
}
