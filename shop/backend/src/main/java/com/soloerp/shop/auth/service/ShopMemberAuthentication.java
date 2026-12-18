package com.soloerp.shop.auth.service;

import java.util.Locale;
import java.util.UUID;

import com.soloerp.shop.auth.dto.MemberAccess;
import com.soloerp.shop.auth.dto.MemberCredentials.Login;
import com.soloerp.shop.auth.dto.MemberCredentials.Register;
import com.soloerp.shop.auth.dto.MemberIdentity;
import com.soloerp.shop.auth.repository.ShopMemberAccounts;
import com.soloerp.shop.auth.security.ShopCustomerTokens;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShopMemberAuthentication {
    private final ShopMemberAccounts accounts;
    private final ShopCustomerTokens tokens;
    private final Pbkdf2PasswordEncoder passwords = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final String absentAccountHash = passwords.encode(UUID.randomUUID().toString());

    ShopMemberAuthentication(ShopMemberAccounts accounts, ShopCustomerTokens tokens) {
        this.accounts = accounts;
        this.tokens = tokens;
    }

    @Transactional
    public MemberAccess register(Register input) {
        tokens.requireSigningKey();
        String email = canonicalEmail(input.email());
        try {
            accounts.insert(email, input.displayName().strip(), passwords.encode(input.password()));
        } catch (DuplicateKeyException duplicate) {
            throw ShopApiProblem.MEMBER_EMAIL_CONFLICT.exception();
        }
        return tokens.issue(accounts.findForLogin(email).orElseThrow().identity());
    }

    public MemberAccess login(Login input) {
        tokens.requireSigningKey();
        var account = accounts.findForLogin(canonicalEmail(input.email())).orElse(null);
        // 존재 여부나 비활성 상태와 관계없이 해시 비교를 실행하고 같은 로그인 오류를 반환한다.
        String hash = account == null ? absentAccountHash : account.passwordHash();
        if (!passwords.matches(input.password(), hash) || account == null || !account.active()) {
            throw ShopApiProblem.INVALID_MEMBER_LOGIN.exception();
        }
        return tokens.issue(account.identity());
    }

    public MemberIdentity current(Jwt jwt) {
        return accounts.findIdentity(Long.parseLong(jwt.getSubject()))
                .orElseThrow(ShopApiProblem.INVALID_MEMBER_LOGIN::exception);
    }

    @Transactional
    public void logout(Jwt jwt) {
        accounts.revoke(UUID.fromString(jwt.getId()), jwt.getExpiresAt());
    }

    private static String canonicalEmail(String email) {
        return email.toLowerCase(Locale.ROOT);
    }
}