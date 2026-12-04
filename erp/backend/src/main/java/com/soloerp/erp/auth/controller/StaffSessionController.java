package com.soloerp.erp.auth.controller;

import com.soloerp.erp.auth.dto.CsrfResponse;
import com.soloerp.erp.auth.dto.LoginRequest;
import com.soloerp.erp.auth.dto.StaffSession;
import com.soloerp.erp.auth.security.StaffPrincipal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/auth", produces = MediaType.APPLICATION_JSON_VALUE)
public class StaffSessionController {

    private final AuthenticationManager staffAuthentication;
    private final SessionAuthenticationStrategy sessions;
    private final SecurityContextRepository contexts;
    private final LogoutHandler logout;

    StaffSessionController(AuthenticationManager staffAuthentication, SessionAuthenticationStrategy sessions,
                           SecurityContextRepository contexts, LogoutHandler logout) {
        this.staffAuthentication = staffAuthentication;
        this.sessions = sessions;
        this.contexts = contexts;
        this.logout = logout;
    }

    // 로그인 전과 로그인 성공 후에 사용할 CSRF 토큰을 반환한다.
    @GetMapping("/csrf")
    CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getToken());
    }

    // 직원 계정을 인증하고 세션 ID를 교체한다. 기존 CSRF 토큰은 이때 무효화된다.
    @PostMapping(path = "/sessions", consumes = MediaType.APPLICATION_JSON_VALUE)
    StaffSession login(@Valid @RequestBody LoginRequest login, HttpServletRequest request,
                       HttpServletResponse response) {
        var authenticated = staffAuthentication.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(login.loginId(), login.password()));
        sessions.onAuthentication(authenticated, request, response);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authenticated);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        return ((StaffPrincipal) authenticated.getPrincipal()).session();
    }

    // 현재 세션에 저장된 직원 정보와 역할, 소속 장소를 반환한다.
    @GetMapping("/session")
    StaffSession session(@AuthenticationPrincipal StaffPrincipal staff) {
        return staff.session();
    }

    // 인증 세션을 무효화하고 ERP 세션 쿠키를 만료시킨다.
    @DeleteMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        logout.logout(request, response, authentication);
    }
}
