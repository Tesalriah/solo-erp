package com.soloerp.erp.integrationops.service;

import java.util.function.Supplier;

import com.soloerp.erp.integrationops.repository.IntegrationLog;
import com.soloerp.erp.web.ApiProblem;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

@Service
public class ChannelAttempts {
    private static final Logger logger = LoggerFactory.getLogger(ChannelAttempts.class);
    private final IntegrationLog log;
    private final MeterRegistry metrics;

    ChannelAttempts(IntegrationLog log, MeterRegistry metrics) {
        this.log = log;
        this.metrics = metrics;
    }

    // 업무 트랜잭션이 끝난 뒤 결과를 기록하고 원래 성공·오류 응답을 유지한다.
    public <T> T track(Jwt channel, Operation operation, String transaction, String trace, Supplier<T> action) {
        T output;
        try {
            output = action.get();
        } catch (ApiProblem failure) {
            record(channel, operation, transaction, trace,
                    failure.status().is5xxServerError() ? Outcome.RETRY_PENDING : Outcome.REQUIRES_REVIEW, failure.code());
            throw failure;
        } catch (AccessDeniedException failure) {
            record(channel, operation, transaction, trace, Outcome.REQUIRES_REVIEW, "FORBIDDEN");
            throw failure;
        } catch (RuntimeException failure) {
            record(channel, operation, transaction, trace, Outcome.RETRY_PENDING, "INTERNAL_ERROR");
            throw failure;
        }
        record(channel, operation, transaction, trace, Outcome.SUCCEEDED, null);
        return output;
    }

    private void record(Jwt channel, Operation operation, String transaction, String trace, Outcome outcome, String reason) {
        String source = channel.getClaimAsString("source_system");
        String channelLabel = "POS".equals(source) || "SHOP".equals(source) ? source : "UNKNOWN";
        // 거래·추적 ID는 시도 로그에서만 확인하고 지표는 고정된 값으로 집계한다.
        metrics.counter("soloerp.erp.integration.attempts", "source", channelLabel, "operation", operation.name(),
                "outcome", outcome.name()).increment();
        try {
            log.append(channel.getSubject(), source, operation.name(), transaction, trace, outcome.name(), reason);
        } catch (DataAccessException unavailable) {
            logger.warn("ERP 연동 시도 저장 실패 (추적 ID {})", trace);
        }
    }

    // 일반 연동 시도 로그의 보관 기간은 90일이다.
    @Scheduled(fixedDelayString = "${erp.integration.log-cleanup-delay-ms:60000}")
    void purge() {
        log.purge();
    }

    private enum Outcome {
        SUCCEEDED, RETRY_PENDING, REQUIRES_REVIEW
    }

    public enum Operation {
        RESERVATION_CREATE, SALE_CONFIRM, RETURN_CREATE
    }
}
