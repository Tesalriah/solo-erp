package com.soloerp.erp.integrationops.dto;

import java.time.Instant;

/** 보존 기간 안의 ERP 채널 연동 시도 한 건이다. */
public record IntegrationRecord(String id, String sourceSystem, String transactionId, String traceId,
                                String operation, String status, long attemptCount, Instant occurredAt) {
}
