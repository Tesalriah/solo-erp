package com.soloerp.erp.integrationauth.service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Supplier;

import com.soloerp.erp.web.ApiProblem;

import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

@Component
public class ChannelWrites {
    private final ObjectMapper json;
    private final TransactionTemplate writes;

    ChannelWrites(ObjectMapper json, PlatformTransactionManager manager) {
        this.json = json;
        this.writes = new TransactionTemplate(manager);
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // 잠금 충돌이 발생하면 기존 트랜잭션 전체가 롤백된 뒤 한 번만 다시 실행한다.
    public <T> T transact(Supplier<T> action) {
        try {
            return writes.execute(ignored -> action.get());
        } catch (PessimisticLockingFailureException first) {
            try {
                return writes.execute(ignored -> action.get());
            } catch (PessimisticLockingFailureException second) {
                throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "재고를 잠시 후 다시 확인해 주세요.");
            }
        }
    }

    public String hash(Object input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(input)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("요청 해시 알고리즘을 초기화할 수 없습니다.", error);
        }
    }

    public static String key(String key) {
        if (key == null || key.isBlank() || key.codePointCount(0, key.length()) > 64) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Idempotency-Key는 1자 이상 64자 이하입니다.");
        }
        return key;
    }

    public static void verifyHash(String expected, String actual) {
        if (!expected.equals(actual)) {
            throw new ApiProblem(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "같은 요청 식별자에 다른 내용이 등록돼 있습니다.");
        }
    }
}
