package com.soloerp.shop.auth.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;

import com.soloerp.shop.auth.dto.MemberAccess;
import com.soloerp.shop.auth.dto.MemberIdentity;
import com.soloerp.shop.auth.repository.ShopMemberAccounts;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

@Component
public class ShopCustomerTokens implements JwtDecoder {
    static final String ISSUER = "https://shop.soloerp.invalid";
    static final String AUDIENCE = "soloerp-shop-customer-api";
    private static final Duration TTL = Duration.ofMinutes(15);

    private final JwtEncoder encoder;
    private final JwtDecoder decoder;
    private final ShopMemberAccounts accounts;

    ShopCustomerTokens(@Value("${shop.auth.jwt-key}") String encodedKey, ShopMemberAccounts accounts) {
        this.accounts = accounts;
        if (encodedKey.isBlank()) {
            encoder = null;
            decoder = null;
            return;
        }
        var key = secretKey(encodedKey);
        encoder = NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build();
        var verifier = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        verifier.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(Duration.ZERO), new JwtIssuerValidator(ISSUER),
                ShopCustomerTokens::validateClaims));
        decoder = verifier;
    }

    private static SecretKeySpec secretKey(String encodedKey) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException malformed) {
            throw new IllegalStateException("Shop 고객 JWT 키를 Base64로 설정해 주세요.");
        }
        if (bytes.length < 32) {
            throw new IllegalStateException("Shop 고객 JWT 키는 32바이트 이상이어야 합니다.");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    private static OAuth2TokenValidatorResult validateClaims(Jwt jwt) {
        if (jwt.getExpiresAt() == null || jwt.getSubject() == null || jwt.getId() == null
                || jwt.getAudience() == null || !jwt.getAudience().contains(AUDIENCE)) {
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        }
        try {
            if (Long.parseLong(jwt.getSubject()) > 0) {
                UUID.fromString(jwt.getId());
                return OAuth2TokenValidatorResult.success();
            }
        } catch (IllegalArgumentException malformed) {
            // 식별자 구문이 맞지 않으면 데이터베이스를 조회하지 않는다.
        }
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }

    public void requireSigningKey() {
        if (encoder == null) {
            throw ShopApiProblem.CUSTOMER_AUTH_UNAVAILABLE.exception();
        }
    }

    // 고객 토큰에는 Shop 회원 식별자만 넣고 ERP 서비스 인증과 독립된 키·대상으로 서명한다.
    public MemberAccess issue(MemberIdentity member) {
        requireSigningKey();
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(ISSUER).audience(List.of(AUDIENCE))
                .subject(member.memberId()).id(UUID.randomUUID().toString())
                .issuedAt(now).notBefore(now).expiresAt(now.plus(TTL)).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        String jwt = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new MemberAccess(jwt, "Bearer", TTL.toSeconds(), member);
    }

    @Override
    public Jwt decode(String encoded) throws JwtException {
        if (decoder == null) {
            throw new BadJwtException("Shop 고객 인증 미설정");
        }
        Jwt verified = decoder.decode(encoded);
        if (!accounts.isActive(Long.parseLong(verified.getSubject()), UUID.fromString(verified.getId()))) {
            throw new BadJwtException("사용할 수 없는 Shop 고객 토큰");
        }
        return verified;
    }
}