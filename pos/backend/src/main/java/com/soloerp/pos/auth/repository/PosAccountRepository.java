package com.soloerp.pos.auth.repository;

import java.io.Serializable;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PosAccountRepository {
    private static final String ACTIVE_SCOPE = """
            FROM user_account a
            JOIN employee e ON e.id = a.employee_id
            JOIN store s ON s.id = e.store_id
            WHERE a.active = TRUE AND e.active = TRUE AND s.active = TRUE
            """;

    private final JdbcClient jdbc;

    PosAccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 세 계층이 모두 활성인 계정만 로그인에 사용할 수 있다.
    public Optional<Account> findForLogin(String loginId) {
        return jdbc.sql("""
                SELECT a.id, a.login_id, a.password_hash, e.id, s.id, e.erp_employee_code, s.erp_location_code
                """ + ACTIVE_SCOPE + " AND a.login_id = :loginId")
                .param("loginId", loginId)
                .query((row, number) -> new Account(row.getString(2), row.getString(3),
                        new StoreScope(row.getLong(1), row.getLong(4), row.getLong(5),
                                row.getString(6), row.getString(7))))
                .optional();
    }

    // 로그인 뒤 로컬 계정이나 매장 매핑이 변경되면 기존 세션의 권한을 사용하지 않는다.
    public boolean isCurrent(StoreScope scope) {
        return jdbc.sql("SELECT 1 " + ACTIVE_SCOPE + """
                 AND a.id = :accountId AND e.id = :employeeId AND s.id = :storeId
                 AND e.erp_employee_code = :employeeCode AND s.erp_location_code = :locationCode
                """)
                .param("accountId", scope.accountId())
                .param("employeeId", scope.employeeId())
                .param("storeId", scope.storeId())
                .param("employeeCode", scope.erpEmployeeCode())
                .param("locationCode", scope.erpLocationCode())
                .query(Integer.class).optional().isPresent();
    }

    public record Account(String loginId, String passwordHash, StoreScope scope) {
        @Override
        public String toString() {
            return "Account[credentials omitted]";
        }
    }

    /** 세션이 발급된 계정·직원·매장과 당시 ERP 매핑을 묶는다. */
    public record StoreScope(long accountId, long employeeId, long storeId, String erpEmployeeCode,
                             String erpLocationCode) implements Serializable {
    }
}
