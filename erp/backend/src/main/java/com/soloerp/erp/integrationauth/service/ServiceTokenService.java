package com.soloerp.erp.integrationauth.service;

import java.nio.charset.StandardCharsets;
import java.net.URLDecoder;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import com.soloerp.erp.integrationauth.dto.ServiceTokenResponse;
import com.soloerp.erp.integrationauth.repository.ServiceClientRepository;
import com.soloerp.erp.integrationauth.security.ServiceJwtTokens;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtEncodingException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ServiceTokenService {
    private final ServiceClientRepository clients;
    private final PasswordEncoder passwords;
    private final ServiceJwtTokens tokens;
    private final String unknownClientHash;

    ServiceTokenService(ServiceClientRepository clients, PasswordEncoder passwords, ServiceJwtTokens tokens) {
        this.clients = clients;
        this.passwords = passwords;
        this.tokens = tokens;
        this.unknownClientHash = passwords.encode(UUID.randomUUID().toString());
    }

    @Transactional(readOnly = true)
    public ServiceTokenResponse issue(String authorization, String grantType, String scope) {
        if (!"client_credentials".equals(grantType)) {
            throw new RequestError(grantType == null ? "invalid_request" : "unsupported_grant_type");
        }
        var credentials = credentials(authorization);
        try {
            var client = clients.find(credentials.getFirst()).orElse(null);
            // 미등록 클라이언트에서도 동일한 종류의 해시 검사를 수행한다.
            boolean matched = passwords.matches(credentials.getLast(), client == null ? unknownClientHash : client.secretHash());
            if (!matched || client == null || !client.active()) {
                throw new RequestError("invalid_client");
            }
            var allowed = clients.scopes(client.id());
            var requested = requestedScopes(scope, allowed);
            if (requested.isEmpty() || !allowed.containsAll(requested)) {
                throw new RequestError("invalid_scope");
            }
            String value = tokens.issue(client.clientId(), requested, clients.locations(client.id()), client.sourceSystem());
            return new ServiceTokenResponse(value, "Bearer", ServiceJwtTokens.LIFETIME_SECONDS, String.join(" ", requested));
        } catch (DataAccessException | JwtEncodingException error) {
            throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "서비스 토큰을 발급할 수 없습니다.");
        }
    }

    private static List<String> requestedScopes(String scope, List<String> allowed) {
        if (scope == null) {
            return allowed;
        }
        if (scope.length() > 512 || !scope.matches("[A-Za-z0-9:_-]+( +[A-Za-z0-9:_-]+)*")) {
            throw new RequestError("invalid_scope");
        }
        return Arrays.stream(scope.split(" +")).distinct().toList();
    }

    private static List<String> credentials(String header) {
        if (header == null || header.length() > 4096 || !header.regionMatches(true, 0, "Basic ", 0, 6)) {
            throw new RequestError("invalid_client");
        }
        try {
            var decoded = new String(Base64.getDecoder().decode(header.substring(6)), StandardCharsets.UTF_8);
            int separator = decoded.indexOf(':');
            if (separator < 1) {
                throw new RequestError("invalid_client");
            }
            var id = URLDecoder.decode(decoded.substring(0, separator), StandardCharsets.UTF_8);
            var secret = URLDecoder.decode(decoded.substring(separator + 1), StandardCharsets.UTF_8);
            if (!id.matches("[A-Za-z0-9_-]{1,64}") || secret.isBlank() || secret.length() > 512) {
                throw new RequestError("invalid_client");
            }
            return List.of(id, secret);
        } catch (IllegalArgumentException error) {
            throw new RequestError("invalid_client");
        }
    }

    public static final class RequestError extends RuntimeException {
        public RequestError(String code) {
            super(code);
        }
    }
}
