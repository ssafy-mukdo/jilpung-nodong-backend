package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.security.AuthRequestFilter;
import com.ssafy.jilpungnodong.security.CurrentMemberConverter;
import com.ssafy.jilpungnodong.security.SecurityErrorHandler;
import com.ssafy.jilpungnodong.security.jwt.JwtProperties;

import java.io.IOException;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

@Configuration
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtProperties properties,
            SecurityErrorHandler errors,
            CurrentMemberConverter currentMemberConverter
    ) throws Exception {
        http
                // Bearer API는 쿠키 인증을 하지 않는다. 쿠키 변경 API는 아래 필터로 CSRF를 방어한다.
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/members",
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/logout"
                        ).permitAll()
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())

                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors))

                .oauth2ResourceServer(oauth -> oauth
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors)
                        .bearerTokenResolver(request -> {
                            // 공개 인증 API는 만료된 Access Token 헤더가 있어도 수행한다.
                            String path = request.getRequestURI().substring(request.getContextPath().length());

                            if ("POST".equals(request.getMethod()) && (path.equals("/api/v1/members")
                                    || path.equals("/api/v1/auth/login") || path.equals("/api/v1/auth/refresh")
                                    || path.equals("/api/v1/auth/logout"))) {
                                return null;
                            }

                            return new DefaultBearerTokenResolver()
                                    .resolve(request);
                        })
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(currentMemberConverter)))

                .addFilterBefore(new AuthRequestFilter(properties, errors), UsernamePasswordAuthenticationFilter.class)
                .addFilterAt(corsFilter(properties, errors), CorsFilter.class);

        return http.build();
    }

    private CorsFilter corsFilter(JwtProperties properties, SecurityErrorHandler errors) {
        CorsFilter filter = new CorsFilter(corsConfigurationSource(properties));

        filter.setCorsProcessor(new DefaultCorsProcessor() {
            @Override
            protected void rejectRequest(ServerHttpResponse response) throws IOException {
                errors.rejectCorsRequest(response);
            }
        });

        return filter;
    }

    private CorsConfigurationSource corsConfigurationSource(JwtProperties properties) {
        CorsConfiguration config = new CorsConfiguration();

        config.setAllowedOrigins(properties.allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Requested-With"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);

        return source;
    }
}
