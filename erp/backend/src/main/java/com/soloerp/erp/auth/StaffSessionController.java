package com.soloerp.erp.auth;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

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

    @GetMapping("/csrf")
    CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getToken());
    }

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

    @GetMapping("/session")
    StaffSession session(@AuthenticationPrincipal StaffPrincipal staff) {
        return staff.session();
    }

    @DeleteMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        logout.logout(request, response, authentication);
    }

    record CsrfResponse(String token) {
    }

    record LoginRequest(@NotEmpty @Size(max = 160) String loginId,
                        @NotEmpty @Size(max = 128) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
                        String password) {
        @Override
        public String toString() {
            return "LoginRequest[credentials omitted]";
        }
    }
}
