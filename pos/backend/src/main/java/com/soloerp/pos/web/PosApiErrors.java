package com.soloerp.pos.web;

import java.io.IOException;
import java.util.UUID;

import com.soloerp.pos.web.PosApiProblem.PosApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import tools.jackson.databind.ObjectMapper;

@RestControllerAdvice
public class PosApiErrors implements AuthenticationEntryPoint, AccessDeniedHandler {
    private final ObjectMapper json;

    PosApiErrors(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException error)
            throws IOException {
        write(response, authenticationProblem(error));
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException error)
            throws IOException {
        write(response, error instanceof CsrfException ? PosApiProblem.CSRF_INVALID : PosApiProblem.FORBIDDEN);
    }

    // 필터에서 요청을 차단할 때도 컨트롤러와 같은 오류 구조를 반환한다.
    public void write(HttpServletResponse response, PosApiProblem problem) throws IOException {
        response.setStatus(problem.status().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), body(response, problem));
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ErrorBody> authentication(AuthenticationException error, HttpServletResponse response) {
        return respond(response, authenticationProblem(error));
    }

    @ExceptionHandler(PosApiException.class)
    ResponseEntity<ErrorBody> application(PosApiException error, HttpServletResponse response) {
        return respond(response, error.problem());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> invalidBody(HttpServletResponse response) {
        return respond(response, PosApiProblem.INVALID_REQUEST);
    }

    private static PosApiProblem authenticationProblem(AuthenticationException error) {
        return error instanceof AuthenticationServiceException
                ? PosApiProblem.INTERNAL_ERROR : PosApiProblem.UNAUTHENTICATED;
    }

    private static ResponseEntity<ErrorBody> respond(HttpServletResponse response, PosApiProblem problem) {
        return ResponseEntity.status(problem.status()).body(body(response, problem));
    }

    private static ErrorBody body(HttpServletResponse response, PosApiProblem problem) {
        var traceId = UUID.randomUUID().toString();
        response.setHeader("X-Trace-Id", traceId);
        return new ErrorBody(problem.code(), problem.message(), traceId);
    }

    record ErrorBody(String code, String message, String traceId) {
    }
}
