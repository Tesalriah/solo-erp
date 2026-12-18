package com.soloerp.shop.web;

import java.util.Map;
import java.util.UUID;

import com.soloerp.shop.web.ShopApiProblem.Failure;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ShopApiErrors {
    // 요청에 포함된 비밀번호와 파서의 내부 오류 메시지는 응답에 반환하지 않는다.
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, String>> invalidMemberInput() {
        return domain(ShopApiProblem.INVALID_MEMBER_INPUT.exception());
    }

    // ERP 오류 본문과 서비스 자격증명은 방문자에게 전달하지 않는다.
    @ExceptionHandler(Failure.class)
    ResponseEntity<Map<String, String>> domain(Failure failure) {
        var problem = failure.problem;
        var trace = UUID.randomUUID().toString();
        return ResponseEntity.status(problem.status).header("X-Trace-Id", trace)
                .body(Map.of("code", problem.code, "message", problem.message, "traceId", trace));
    }
}
