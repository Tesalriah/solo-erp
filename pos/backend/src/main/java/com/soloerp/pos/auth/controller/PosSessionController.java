package com.soloerp.pos.auth.controller;

import com.soloerp.pos.auth.dto.LoginRequest;
import com.soloerp.pos.auth.dto.PosSession;
import com.soloerp.pos.auth.security.PosPrincipal;
import com.soloerp.pos.auth.service.PosStoreAccess;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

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

import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(path = "/api/v1/auth", produces = MediaType.APPLICATION_JSON_VALUE)
public class PosSessionController {
    private final AuthenticationManager authentication;
    private final PosStoreAccess storeAccess;
    private final SessionAuthenticationStrategy sessions;
    private final SecurityContextRepository contexts;
    private final LogoutHandler logout;

    PosSessionController(AuthenticationManager authentication, PosStoreAccess storeAccess,
                         SessionAuthenticationStrategy sessions, SecurityContextRepository contexts,
                         LogoutHandler logout) {
        this.authentication = authentication;
        this.storeAccess = storeAccess;
        this.sessions = sessions;
        this.contexts = contexts;
        this.logout = logout;
    }

    // 브라우저가 로그인 전과 성공 직후에 사용할 CSRF 토큰을 발급한다.
    @GetMapping("/csrf")
    CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getToken());
    }

    // ERP의 재직·매장 검증까지 통과한 로컬 직원의 인증만 세션에 저장한다.
    @PostMapping(path = "/sessions", consumes = MediaType.APPLICATION_JSON_VALUE)
    PosSession login(@RequestBody JsonNode body, HttpServletRequest request, HttpServletResponse response) {
        var login = LoginRequest.from(body);
        var authenticated = authentication.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(login.loginId(), login.password()));
        var staff = (PosPrincipal) authenticated.getPrincipal();
        storeAccess.verify(staff.scope());

        sessions.onAuthentication(authenticated, request, response);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authenticated);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        return staff.session();
    }

    // 필터가 ERP 권한을 다시 확인한 뒤 현재 세션의 매장 범위를 반환한다.
    @GetMapping("/session")
    PosSession session(@AuthenticationPrincipal PosPrincipal staff) {
        return staff.session();
    }

    // ERP에 연결할 수 없는 상태에서도 POS 세션과 쿠키를 종료할 수 있다.
    @DeleteMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(Authentication auth, HttpServletRequest request, HttpServletResponse response) {
        logout.logout(request, response, auth);
    }

    /** 브라우저가 X-CSRF-Token 요청 헤더에 넣을 토큰이다. */
    record CsrfResponse(String token) {
    }
}
