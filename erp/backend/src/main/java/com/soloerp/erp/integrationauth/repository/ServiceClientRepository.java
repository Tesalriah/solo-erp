package com.soloerp.erp.integrationauth.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ServiceClientRepository {
    private final JdbcClient jdbc;

    ServiceClientRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Client(long id, String clientId, String secretHash, boolean active, String sourceSystem) {
    }

    public Optional<Client> find(String clientId) {
        return jdbc.sql("""
                SELECT id, client_id, secret_hash, active, source_system FROM integration_client WHERE client_id = :clientId
                """).param("clientId", clientId).query((row, index) -> new Client(
                row.getLong("id"), row.getString("client_id"), row.getString("secret_hash"), row.getBoolean("active"), row.getString("source_system")))
                .optional();
    }

    public List<String> scopes(long id) {
        return jdbc.sql("SELECT scope FROM integration_client_scope WHERE integration_client_id = :id ORDER BY scope")
                .param("id", id).query(String.class).list();
    }

    // 발급 시점에 유효한 장소를 토큰에 싣고, 채널 요청마다 자격증명을 다시 조회하지 않는다.
    public List<String> locations(long id) {
        return jdbc.sql("""
                SELECT l.code FROM integration_client_location icl JOIN location l ON l.id = icl.location_id
                WHERE icl.integration_client_id = :id AND l.active = true ORDER BY l.code
                """).param("id", id).query(String.class).list();
    }
}
