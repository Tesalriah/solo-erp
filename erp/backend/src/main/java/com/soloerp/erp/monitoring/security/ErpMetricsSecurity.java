package com.soloerp.erp.monitoring.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@Profile("erp-metrics")
class ErpMetricsSecurity {
    private static final String SCRAPE_PATH = "/actuator/prometheus";

    // Prometheus는 업무 세션이나 채널 토큰 대신 이 필터의 전용 계정으로만 지표를 읽는다.
    @Bean
    @Order(0)
    SecurityFilterChain erpMetrics(HttpSecurity http, PasswordEncoder passwords,
                                   @Value("${ERP_METRICS_USERNAME:}") String username,
                                   @Value("${ERP_METRICS_PASSWORD:}") String password) throws Exception {
        if (username.isBlank() || password.isBlank()) {
            throw new IllegalStateException("ERP 지표 수집 전용 계정의 환경 변수를 확인해 주세요.");
        }
        var reader = User.withUsername(username).password(passwords.encode(password)).roles("METRICS_READ").build();
        var provider = new DaoAuthenticationProvider(new InMemoryUserDetailsManager(reader));
        provider.setPasswordEncoder(passwords);
        return http.securityMatcher(EndpointRequest.to("prometheus"))
                .authenticationManager(new ProviderManager(provider))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .httpBasic(Customizer.withDefaults())
                .authorizeHttpRequests(auth -> auth.requestMatchers(HttpMethod.GET, SCRAPE_PATH)
                        .hasRole("METRICS_READ").anyRequest().denyAll())
                .build();
    }
}
