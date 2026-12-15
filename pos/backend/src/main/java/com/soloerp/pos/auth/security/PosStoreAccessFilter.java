package com.soloerp.pos.auth.security;

import java.io.IOException;

import com.soloerp.pos.auth.service.PosStoreAccess;
import com.soloerp.pos.web.PosApiErrors;
import com.soloerp.pos.web.PosApiProblem.PosApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

final class PosStoreAccessFilter extends OncePerRequestFilter {
    private final PosStoreAccess storeAccess;
    private final PosApiErrors errors;

    PosStoreAccessFilter(PosStoreAccess storeAccess, PosApiErrors errors) {
        this.storeAccess = storeAccess;
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // CSRF 발급은 공개다. 로그인은 세션 생성 전에 확인하고 로그아웃은 장애 중에도 허용한다.
        return !PosSecurityConfiguration.POS_API.matches(request) || PosSecurityConfiguration.CSRF.matches(request)
                || PosSecurityConfiguration.LOGIN.matches(request) || PosSecurityConfiguration.LOGOUT.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var principal = (PosPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        try {
            storeAccess.verify(principal.scope());
        } catch (PosApiException error) {
            errors.write(response, error.problem());
            return;
        }
        chain.doFilter(request, response);
    }
}
