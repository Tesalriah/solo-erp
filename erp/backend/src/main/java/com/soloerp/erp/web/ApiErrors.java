package com.soloerp.erp.web;

import java.io.IOException;
import java.sql.SQLException;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import tools.jackson.databind.ObjectMapper;

@RestControllerAdvice
public class ApiErrors implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final ObjectMapper json;

    ApiErrors(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException error)
            throws IOException {
        var result = authenticationFailure(error, response);
        write(response, result);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException error)
            throws IOException {
        write(response, accessFailure(error, response));
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ErrorBody> authenticationFailure(AuthenticationException error, HttpServletResponse response) {
        if (error instanceof AuthenticationServiceException) {
            return failure(response, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                    "인증을 처리할 수 없습니다.", List.of());
        }
        return failure(response, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "인증이 필요합니다.", List.of());
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ErrorBody> accessFailure(AccessDeniedException error, HttpServletResponse response) {
        if (error instanceof CsrfException) {
            return failure(response, HttpStatus.FORBIDDEN, "CSRF_INVALID", "CSRF 토큰을 다시 조회해 주세요.", List.of());
        }
        return failure(response, HttpStatus.FORBIDDEN, "FORBIDDEN", "접근 권한이 없습니다.", List.of());
    }

    @ExceptionHandler(ApiProblem.class)
    ResponseEntity<ErrorBody> businessFailure(ApiProblem error, HttpServletResponse response) {
        return failure(response, error.status(), error.code(), error.getMessage(), List.of());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ErrorBody> databaseConstraint(DataIntegrityViolationException error, HttpServletResponse response) {
        // 동시 요청이 유일성 사전 검사를 통과해도 DB의 중복 키 오류를 같은 계약으로 반환한다.
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062) {
                return failure(response, HttpStatus.CONFLICT, "DUPLICATE_RESOURCE", "이미 등록된 값입니다.", List.of());
            }
        }
        return failure(response, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "변경을 처리할 수 없습니다.", List.of());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorBody> invalidFields(MethodArgumentNotValidException error, HttpServletResponse response) {
        var fields = error.getBindingResult().getFieldErrors().stream()
                .map(field -> new FieldViolation(field.getField(), "필드의 값이나 길이를 확인해 주세요."))
                .distinct()
                .toList();
        return failure(response, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "요청 값을 확인해 주세요.", fields);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> invalidBody(HttpServletResponse response) {
        return failure(response, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "요청 본문의 형식을 확인해 주세요.", List.of());
    }

    private static ResponseEntity<ErrorBody> failure(HttpServletResponse response, HttpStatus status, String code,
                                                     String message, List<FieldViolation> fields) {
        return ResponseEntity.status(status)
                .body(new ErrorBody(code, message, response.getHeader(TraceIdFilter.TRACE_HEADER), fields));
    }

    private void write(HttpServletResponse response, ResponseEntity<ErrorBody> result) throws IOException {
        response.setStatus(result.getStatusCode().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), result.getBody());
    }

    record ErrorBody(String code, String message, String traceId,
                     @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FieldViolation> fieldErrors) {
    }

    record FieldViolation(String field, String reason) {
    }
}
