package com.soloerp.shop.web;

import com.soloerp.shop.auth.security.ShopCustomerTokens;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
class ShopPublicSecurity {
    private static final String[] PUBLIC_READS = {"/api/v1/products", "/api/v1/products/{productId}",
            "/actuator", "/actuator/health", "/livez", "/readyz"};

    // Shop 업무 API는 Authorization 헤더의 고객 JWT로 인증한다. 관리 지표에는 별도 필터가 적용된다.
    @Bean
    SecurityFilterChain shopPublic(HttpSecurity http, ShopCustomerTokens tokens) throws Exception {
        return http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.decoder(tokens)))
                .authorizeHttpRequests(auth -> auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_READS).permitAll()
                        .requestMatchers(HttpMethod.HEAD, PUBLIC_READS).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/members", "/api/v1/auth/sessions").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/session").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/auth/session").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/cart").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/cart/items/{skuId}").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/cart/items/{skuId}").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/orders").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/orders", "/api/v1/orders/{id}").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/orders/{orderId}/payments",
                                "/api/v1/orders/{orderId}/cancellations", "/api/v1/orders/{orderId}/returns").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/orders/{orderId}/payments",
                                "/api/v1/orders/{orderId}/payments/{paymentId}", "/api/v1/orders/{orderId}/returns",
                                "/api/v1/orders/{orderId}/returns/{returnId}").authenticated()
                        .anyRequest().denyAll())
                .build();
    }
}