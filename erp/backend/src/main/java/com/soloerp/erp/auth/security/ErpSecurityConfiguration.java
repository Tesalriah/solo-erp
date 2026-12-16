package com.soloerp.erp.auth.security;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

import com.soloerp.erp.auth.repository.StaffAccountRepository;
import com.soloerp.erp.web.ApiErrors;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.CompositeLogoutHandler;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

@Configuration
@EnableMethodSecurity
public class ErpSecurityConfiguration {

    @Bean
    SecurityFilterChain erpSecurity(HttpSecurity http, ApiErrors errors, CsrfTokenRepository csrfTokens,
                                    SecurityContextRepository contexts) throws Exception {
        return http
                .securityContext(config -> config.securityContextRepository(contexts))
                .csrf(config -> config.csrfTokenRepository(csrfTokens))
                .exceptionHandling(config -> config.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf", "/actuator", "/actuator/health", "/livez", "/readyz",
                                "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs", "/v3/api-docs/**",
                                "/v3/api-docs.yaml").permitAll()
                        // 세션 없이 로그인할 수 있지만 CSRF 필터의 검증은 적용된다.
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/sessions").permitAll()
                        .requestMatchers("/api/v1/**").authenticated()
                        .anyRequest().denyAll())
                .build();
    }

    @Bean
    AuthenticationManager staffAuthenticationManager(StaffAccountRepository accounts, PasswordEncoder passwords) {
        var provider = new DaoAuthenticationProvider(loginId -> accounts.findByLoginId(loginId)
                .map(StaffPrincipal::new)
                .orElseThrow(() -> new UsernameNotFoundException("Staff account not found")));
        provider.setPasswordEncoder(passwords);
        return new ProviderManager(provider);
    }

    @Bean
    PasswordEncoder staffPasswords() {
        return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    SecurityContextRepository staffSecurityContext() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SessionAuthenticationStrategy staffSessionAuthentication(CsrfTokenRepository csrfTokens) {
        // 로그인 전 세션 ID의 재사용을 막고, 이전 CSRF 토큰도 무효화한다.
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(),
                new CsrfAuthenticationStrategy(csrfTokens)));
    }

    @Bean
    LogoutHandler staffLogout(SecurityContextRepository contexts,
                              @Value("${server.servlet.session.cookie.name}") String cookieName) {
        var handler = new SecurityContextLogoutHandler();
        handler.setSecurityContextRepository(contexts);
        return new CompositeLogoutHandler(handler, new CookieClearingLogoutHandler(cookieName));
    }

    @Bean
    CsrfTokenRepository staffCsrfTokens() {
        return new StaffCsrfTokens();
    }

    private static final class StaffCsrfTokens implements CsrfTokenRepository {
        private final SecureRandom random = new SecureRandom();
        private final HttpSessionCsrfTokenRepository sessions = new HttpSessionCsrfTokenRepository();

        @Override
        public CsrfToken generateToken(HttpServletRequest request) {
            // 마스킹한 토큰은 패딩 없이 Base64URL 문자 64개로 표현된다.
            var bytes = new byte[18];
            random.nextBytes(bytes);
            var token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            return new DefaultCsrfToken("X-CSRF-Token", "_csrf", token);
        }

        @Override
        public void saveToken(CsrfToken token, HttpServletRequest request, HttpServletResponse response) {
            sessions.saveToken(token, request, response);
        }

        @Override
        public CsrfToken loadToken(HttpServletRequest request) {
            return sessions.loadToken(request);
        }
    }
}
