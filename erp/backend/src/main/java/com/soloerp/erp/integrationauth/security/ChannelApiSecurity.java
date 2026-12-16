package com.soloerp.erp.integrationauth.security;

import com.soloerp.erp.web.ApiErrors;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.NullSecurityContextRepository;

@Configuration
public class ChannelApiSecurity {
    private static final String PRODUCTS = "/api/v1/products";
    private static final String PRODUCT_DETAIL = "/api/v1/products/*";
    private static final String RETURNS = "/api/v1/returns";
    private static final String REFUNDS = "/api/v1/returns/*/refund-confirmations";
    private static final String RETURN_DETAIL = "/api/v1/returns/*";
    private static final String POS_ACCESS = "/api/v1/employees/*/pos-access";
    @Bean
    @Order(2)
    SecurityFilterChain channelEndpoints(HttpSecurity http, ServiceJwtTokens tokens, ApiErrors errors) throws Exception {
        // 채널 전용 경로에만 Bearer 인증을 적용하고 직원 세션을 읽거나 저장하지 않는다.
        return http.securityMatcher(PRODUCTS, PRODUCT_DETAIL, "/api/v1/inventories", "/api/v1/inventory-reservations",
                "/api/v1/inventory-reservations/*", "/api/v1/sales", "/api/v1/sales/*", POS_ACCESS, RETURNS, RETURN_DETAIL, REFUNDS)
                .securityContext(config -> config.securityContextRepository(new NullSecurityContextRepository()))
                .sessionManagement(config -> config.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .oauth2ResourceServer(config -> config.jwt(jwt -> jwt.decoder(tokens))
                        .authenticationEntryPoint((request, response, error) -> {
                            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                            errors.commence(request, response, error);
                        }).accessDeniedHandler(errors))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, PRODUCTS, PRODUCT_DETAIL, "/api/v1/inventories", "/api/v1/inventory-reservations",
                                "/api/v1/inventory-reservations/*", "/api/v1/sales", "/api/v1/sales/*", POS_ACCESS, RETURNS, RETURN_DETAIL, REFUNDS).authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/inventory-reservations", "/api/v1/sales", RETURNS, REFUNDS).authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/inventory-reservations/*").authenticated()
                        .anyRequest().denyAll())
                .build();
    }
}
