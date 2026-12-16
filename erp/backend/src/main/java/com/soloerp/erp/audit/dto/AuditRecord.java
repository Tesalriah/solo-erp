package com.soloerp.erp.audit.dto;

import java.time.Instant;

/** 감사 담당자가 검색할 수 있는 업무 변경의 식별 정보다. */
public record AuditRecord(String id, String actorType, String actorId, String operation, String targetType,
                          String targetId, String traceId, String result, Instant occurredAt) {
}
