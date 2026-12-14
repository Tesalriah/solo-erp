package com.soloerp.erp.integrationauth.security;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import com.soloerp.erp.web.ApiProblem;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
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
public class ServiceJwtTokens implements JwtDecoder {
    public static final int LIFETIME_SECONDS = 300;
    static final String AUDIENCE = "soloerp-erp";
    private static final String TOKEN_TYPE = "at+jwt";

    private final String issuer;
    private final JwtEncoder encoder;
    private final JwtDecoder decoder;

    ServiceJwtTokens(@Value("${erp.integration.jwt.issuer:}") String issuer,
                     @Value("${erp.integration.jwt.private-key:}") String key) {
        this.issuer = issuer;
        if (key.isBlank()) {
            encoder = null;
            decoder = null;
            return;
        }
        if (issuer.isBlank()) {
            throw new IllegalStateException("ERP 서비스 토큰 발급자 설정이 필요합니다.");
        }

        try {
            var factory = KeyFactory.getInstance("RSA");
            var parsed = factory.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(key.strip())));
            if (!(parsed instanceof RSAPrivateCrtKey privateKey) || privateKey.getModulus().bitLength() < 2048) {
                throw new IllegalArgumentException("RSA 서명 키가 기준을 충족하지 않습니다.");
            }
            var publicKey = (RSAPublicKey) factory.generatePublic(
                    new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
            encoder = NimbusJwtEncoder.withKeyPair(publicKey, privateKey).build();
            var verifier = NimbusJwtDecoder.withPublicKey(publicKey).signatureAlgorithm(SignatureAlgorithm.RS256)
                    .validateType(false).build();
            verifier.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    new JwtIssuerValidator(issuer), new JwtTimestampValidator(Duration.ZERO), jwt ->
                    TOKEN_TYPE.equals(jwt.getHeaders().get("typ")) && jwt.getAudience() != null
                            && jwt.getAudience().contains(AUDIENCE) && jwt.getExpiresAt() != null
                            && jwt.getSubject() != null && jwt.getSubject().equals(jwt.getClaimAsString("client_id"))
                            && jwt.getClaimAsString("scope") != null
                            ? OAuth2TokenValidatorResult.success()
                            : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
            decoder = verifier;
        } catch (GeneralSecurityException | IllegalArgumentException error) {
            // 설정 오류에서도 키 원문이나 파싱 입력을 로그에 남기지 않는다.
            throw new IllegalStateException("ERP 서비스 RSA 서명 키 설정을 확인해 주세요.");
        }
    }

    public String issue(String clientId, List<String> scopes, List<String> locations) {
        return issue(clientId, scopes, locations, null);
    }

    public String issue(String clientId, List<String> scopes, List<String> locations, String sourceSystem) {
        if (encoder == null) {
            throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "서비스 토큰 발급 설정이 필요합니다.");
        }
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(issuer).subject(clientId).audience(List.of(AUDIENCE))
                .issuedAt(now).expiresAt(now.plusSeconds(LIFETIME_SECONDS))
                .id(UUID.randomUUID().toString()).claim("client_id", clientId)
                .claim("scope", String.join(" ", scopes)).claim("locations", locations);
        if (sourceSystem != null) {
            claims.claim("source_system", sourceSystem);
        }
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).type(TOKEN_TYPE).build(), claims.build())).getTokenValue();
    }

    @Override
    public Jwt decode(String token) throws JwtException {
        if (decoder == null) {
            throw new JwtException("ERP 서비스 토큰 검증 설정이 필요합니다.");
        }
        return decoder.decode(token);
    }
}
