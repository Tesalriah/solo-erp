package com.soloerp.erp.integrationauth.security;

import com.soloerp.erp.integrationauth.controller.ServiceTokenController;
import com.soloerp.erp.web.ApiErrors;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class ServiceTokenSecurity {
    @Bean
    @Order(1)
    SecurityFilterChain tokenEndpoint(HttpSecurity http, ApiErrors errors) throws Exception {
        // 토큰 경로에만 무상태 체인을 적용해 직원 세션과 CSRF 정책을 분리한다.
        return http.securityMatcher(ServiceTokenController.TOKEN_PATH)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(config -> config.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, ServiceTokenController.TOKEN_PATH).permitAll()
                        .anyRequest().denyAll())
                .build();
    }
}
