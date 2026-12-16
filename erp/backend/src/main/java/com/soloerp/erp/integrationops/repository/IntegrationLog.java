package com.soloerp.erp.integrationops.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.soloerp.erp.integrationops.dto.IntegrationQuery;
import com.soloerp.erp.integrationops.dto.IntegrationRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class IntegrationLog {
    private static final String RECENT = "UTC_TIMESTAMP(6) - INTERVAL 90 DAY";
    private static final String RECORD = """
            SELECT log.id,c.source_system,log.transaction_id,log.trace_id,log.operation,log.result,log.occurred_at,
                (SELECT COUNT(*) FROM integration_log prior
                    WHERE prior.integration_client_id=log.integration_client_id AND prior.operation=log.operation
                    AND prior.transaction_id=log.transaction_id AND prior.occurred_at>=
            """ + RECENT + """
                    AND (prior.occurred_at<log.occurred_at OR
                        (prior.occurred_at=log.occurred_at AND prior.id<=log.id))) AS attempt_count
            FROM integration_log log JOIN integration_client c ON c.id=log.integration_client_id
            WHERE c.source_system IN ('POS','SHOP') AND log.transaction_id IS NOT NULL
                AND log.result IN ('PENDING','SUCCEEDED','RETRY_PENDING','REQUIRES_REVIEW')
                AND log.occurred_at>=
            """ + RECENT + "\n";
    private final JdbcClient jdbc;

    IntegrationLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 검증된 클라이언트 식별자와 업무 결과만 기록한다.
    public void append(String client, String source, String operation, String transaction,
                       String trace, String status, String reason) {
        jdbc.sql("""
                INSERT INTO integration_log (integration_client_id,operation,transaction_id,trace_id,result,reason,occurred_at)
                SELECT id,:operation,:transaction,:trace,:status,:reason,UTC_TIMESTAMP(6)
                FROM integration_client WHERE client_id=:client AND source_system=:source
                """).param("client", client).param("source", source).param("operation", operation)
                .param("transaction", transaction).param("trace", trace).param("status", status)
                .param("reason", reason, Types.VARCHAR).update();
    }

    public List<IntegrationRecord> list(IntegrationQuery query) {
        return jdbc.sql(RECORD + """
                AND (:transaction IS NULL OR log.transaction_id=:transaction)
                AND (:trace IS NULL OR log.trace_id=:trace)
                AND (:status IS NULL OR log.result=:status)
                AND (:first IS NULL OR log.occurred_at>=:first)
                AND (:last IS NULL OR log.occurred_at<=:last)
                ORDER BY log.occurred_at DESC,log.id DESC LIMIT :limit OFFSET :offset
                """).param("transaction", query.transaction(), Types.VARCHAR).param("trace", query.trace(), Types.VARCHAR)
                .param("status", query.status(), Types.VARCHAR).param("first", query.from(), Types.TIMESTAMP)
                .param("last", query.to(), Types.TIMESTAMP).param("limit", query.page().size() + 1)
                .param("offset", query.page().offset()).query(IntegrationLog::record).list();
    }

    public Optional<IntegrationRecord> detail(long id) {
        return jdbc.sql(RECORD + " AND log.id=:id").param("id", id).query(IntegrationLog::record).optional();
    }

    public void purge() {
        jdbc.sql("DELETE FROM integration_log WHERE occurred_at<" + RECENT + " ORDER BY occurred_at,id LIMIT 5000").update();
    }

    private static IntegrationRecord record(ResultSet row, int index) throws SQLException {
        return new IntegrationRecord(Long.toString(row.getLong("id")), row.getString("source_system"),
                row.getString("transaction_id"), row.getString("trace_id"), row.getString("operation"),
                row.getString("result"), row.getLong("attempt_count"),
                row.getObject("occurred_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
    }
}
