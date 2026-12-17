package com.soloerp.pos.auth.security;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

import com.soloerp.pos.auth.repository.PosAccountRepository;
import com.soloerp.pos.auth.service.PosStoreAccess;
import com.soloerp.pos.web.PosApiErrors;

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
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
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
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

@Configuration
public class PosSecurityConfiguration {
    static final RequestMatcher POS_API = PathPatternRequestMatcher.withDefaults().matcher("/api/v1/**");
    static final RequestMatcher CSRF = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/api/v1/auth/csrf");
    static final RequestMatcher LOGIN = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v1/auth/sessions");
    static final RequestMatcher LOGOUT = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.DELETE, "/api/v1/auth/session");

    @Bean
    SecurityFilterChain posSecurity(HttpSecurity http, PosApiErrors errors, CsrfTokenRepository csrfTokens,
                                    SecurityContextRepository contexts, PosStoreAccess storeAccess) throws Exception {
        return http
                .securityContext(config -> config.securityContextRepository(contexts))
                .csrf(config -> config.csrfTokenRepository(csrfTokens))
                .exceptionHandling(config -> config.authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(CSRF, LOGIN).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator", "/actuator/health", "/livez", "/readyz").permitAll()
                        .requestMatchers(POS_API).authenticated()
                        .anyRequest().denyAll())
                // Spring Security에서 인증된 뒤, 컨트롤러가 데이터를 읽기 전에 ERP를 조회한다.
                .addFilterAfter(new PosStoreAccessFilter(storeAccess, errors), AuthorizationFilter.class)
                .build();
    }

    @Bean
    AuthenticationManager posAuthenticationManager(PosAccountRepository accounts, PasswordEncoder passwords) {
        var provider = new DaoAuthenticationProvider(loginId -> accounts.findForLogin(loginId)
                .map(PosPrincipal::new)
                .orElseThrow(() -> new UsernameNotFoundException("활성 POS 계정을 찾을 수 없습니다.")));
        provider.setPasswordEncoder(passwords);
        return new ProviderManager(provider);
    }

    @Bean
    PasswordEncoder posPasswords() {
        return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    SecurityContextRepository posSecurityContext() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SessionAuthenticationStrategy posSessionAuthentication(CsrfTokenRepository csrfTokens) {
        // 로그인 전 세션 ID와 CSRF 토큰을 재사용할 수 없도록 교체한다.
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(), new CsrfAuthenticationStrategy(csrfTokens)));
    }

    @Bean
    LogoutHandler posLogout(SecurityContextRepository contexts,
                            @Value("${server.servlet.session.cookie.name}") String cookieName) {
        var handler = new SecurityContextLogoutHandler();
        handler.setSecurityContextRepository(contexts);
        return new CompositeLogoutHandler(handler, new CookieClearingLogoutHandler(cookieName));
    }

    @Bean
    CsrfTokenRepository posCsrfTokens() {
        return new PosCsrfTokens();
    }

    private static final class PosCsrfTokens implements CsrfTokenRepository {
        private final SecureRandom random = new SecureRandom();
        private final HttpSessionCsrfTokenRepository sessions = new HttpSessionCsrfTokenRepository();

        @Override
        public CsrfToken generateToken(HttpServletRequest request) {
            // 18바이트를 사용하면 Spring Security 마스킹 후 토큰이 계약의 64자 이내다.
            var bytes = new byte[18];
            random.nextBytes(bytes);
            return new DefaultCsrfToken("X-CSRF-Token", "_csrf", Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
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
