package com.soloerp.shop.web;

import java.util.Map;
import java.util.UUID;

import com.soloerp.shop.web.ShopApiProblem.Failure;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ShopApiErrors {
    // ERP 오류 본문과 서비스 자격증명은 방문자에게 전달하지 않는다.
    @ExceptionHandler(Failure.class)
    ResponseEntity<Map<String, String>> domain(Failure failure) {
        var problem = failure.problem;
        var trace = UUID.randomUUID().toString();
        return ResponseEntity.status(problem.status).header("X-Trace-Id", trace)
                .body(Map.of("code", problem.code, "message", problem.message, "traceId", trace));
    }
}
