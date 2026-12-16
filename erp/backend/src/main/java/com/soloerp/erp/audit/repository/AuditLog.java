package com.soloerp.erp.audit.repository;

import java.sql.Types;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.soloerp.erp.audit.dto.AuditQuery;
import com.soloerp.erp.audit.dto.AuditRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;

/** 업무 변경과 같은 트랜잭션에서 비밀값을 제외한 성공 이력을 기록한다. */
@Repository
public class AuditLog {
    private static final String RETAINED_SINCE = "UTC_TIMESTAMP(6) - INTERVAL 1 YEAR";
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

    // 자유 입력 사유를 제외하고 보존 중인 업무 변경만 최신순으로 조회한다.
    public List<AuditRecord> list(AuditQuery query) {
        return jdbc.sql("""
                SELECT id,actor_type,actor_identifier,operation,target_type,target_identifier,trace_id,result,occurred_at
                FROM audit_log
                WHERE occurred_at>=
                """ + RETAINED_SINCE + """

                AND (:actor IS NULL OR actor_identifier=:actor)
                AND (:operation IS NULL OR operation=:operation)
                AND (:target IS NULL OR target_identifier=:target)
                AND (:trace IS NULL OR trace_id=:trace)
                AND (:first IS NULL OR occurred_at>=:first)
                AND (:last IS NULL OR occurred_at<=:last)
                ORDER BY occurred_at DESC,id DESC LIMIT :limit OFFSET :offset
                """).param("actor", query.actorId(), Types.VARCHAR).param("operation", query.operation(), Types.VARCHAR)
                .param("target", query.targetId(), Types.VARCHAR).param("trace", query.traceId(), Types.VARCHAR)
                .param("first", query.from(), Types.TIMESTAMP).param("last", query.to(), Types.TIMESTAMP)
                .param("limit", query.pagination().size() + 1).param("offset", query.pagination().offset())
                .query((row, index) -> new AuditRecord(Long.toString(row.getLong("id")), row.getString("actor_type"),
                        row.getString("actor_identifier"), row.getString("operation"), row.getString("target_type"),
                        row.getString("target_identifier"), row.getString("trace_id"), row.getString("result"),
                        row.getObject("occurred_at", LocalDateTime.class).toInstant(ZoneOffset.UTC))).list();
    }

    // 오래된 감사 이력만 배치로 삭제해 동시에 발생하는 업무에 미치는 영향을 줄인다.
    @Scheduled(fixedDelayString = "${erp.audit.log-cleanup-delay-ms:60000}")
    public void purge() {
        jdbc.sql("DELETE FROM audit_log WHERE occurred_at<" + RETAINED_SINCE
                + " ORDER BY occurred_at,id LIMIT 5000").update();
    }
}
