package com.soloerp.erp.integrationauth.controller;

import java.util.Map;
import java.util.Set;

import com.soloerp.erp.integrationauth.dto.ServiceTokenResponse;
import com.soloerp.erp.integrationauth.service.ServiceTokenService;
import com.soloerp.erp.integrationauth.service.ServiceTokenService.RequestError;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ServiceTokenController {
    public static final String TOKEN_PATH = "/oauth2/token";
    private static final Set<String> FIELDS = Set.of("grant_type", "scope");
    private final ServiceTokenService tokens;

    ServiceTokenController(ServiceTokenService tokens) {
        this.tokens = tokens;
    }

    // 서버 간 Basic 자격증명으로만 토큰을 발급하고 응답을 캐시에 남기지 않는다.
    @PostMapping(path = TOKEN_PATH, consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ServiceTokenResponse issue(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                      @RequestBody(required = false) MultiValueMap<String, String> form, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.PRAGMA, "no-cache");
        if (form == null || !FIELDS.containsAll(form.keySet()) || form.values().stream().anyMatch(values -> values.size() != 1)) {
            throw new RequestError("invalid_request");
        }
        return tokens.issue(authorization, form.getFirst("grant_type"), form.getFirst("scope"));
    }

    @ExceptionHandler(RequestError.class)
    ResponseEntity<Map<String, String>> oauthError(RequestError error) {
        boolean invalidClient = "invalid_client".equals(error.getMessage());
        var response = ResponseEntity.status(invalidClient ? HttpStatus.UNAUTHORIZED : HttpStatus.BAD_REQUEST)
                .header(HttpHeaders.CACHE_CONTROL, "no-store").header(HttpHeaders.PRAGMA, "no-cache");
        if (invalidClient) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"ERP service token\"");
        }
        return response.body(Map.of("error", error.getMessage()));
    }
}
