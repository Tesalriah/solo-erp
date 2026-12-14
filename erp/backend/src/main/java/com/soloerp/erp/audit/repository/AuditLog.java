package com.soloerp.erp.audit.repository;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 업무 변경과 같은 트랜잭션에서 비밀값을 제외한 성공 이력을 기록한다. */
@Repository
public class AuditLog {
    private final JdbcClient jdbc;

    AuditLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void recordSuccess(String actorType, String actor, String operation, String targetType, String target,
                              String traceId) {
        recordSuccess(actorType, actor, operation, targetType, target, traceId, null);
    }

    public void recordSuccess(String actorType, String actor, String operation, String targetType, String target,
                              String traceId, String reason) {
        jdbc.sql("""
                INSERT INTO audit_log
                    (actor_type, actor_identifier, operation, target_type, target_identifier, trace_id, result, occurred_at, reason)
                VALUES (:actorType, :actor, :operation, :targetType, :target, :traceId, 'SUCCESS', UTC_TIMESTAMP(6), :reason)
                """).param("actorType", actorType).param("actor", actor).param("operation", operation)
                .param("targetType", targetType).param("target", target).param("traceId", traceId).param("reason", reason).update();
    }
}
