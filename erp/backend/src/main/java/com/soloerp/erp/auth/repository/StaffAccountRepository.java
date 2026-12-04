package com.soloerp.erp.auth.repository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class StaffAccountRepository {

    private final JdbcClient jdbc;

    StaffAccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Account> findByLoginId(String loginId) {
        // 역할이나 활성 소속 장소가 없는 직원 계정도 조회할 수 있도록 LEFT JOIN을 사용한다.
        var rows = jdbc.sql("""
                SELECT e.id, e.name, a.login_id, a.password_hash,
                       a.active, e.employment_status, l.code AS location_code,
                       r.code AS role_code, p.code AS permission_code
                FROM user_account a
                JOIN employee e ON e.id = a.employee_id
                LEFT JOIN location l ON l.id = e.location_id AND l.active = 1
                LEFT JOIN employee_role er ON er.employee_id = e.id
                LEFT JOIN `role` r ON r.id = er.role_id
                LEFT JOIN role_permission rp ON rp.role_id = r.id
                LEFT JOIN permission p ON p.id = rp.permission_id
                WHERE a.login_id = :loginId
                ORDER BY r.code, p.code
                """)
                .param("loginId", loginId)
                .query((rs, rowNum) -> new AccountRow(
                        rs.getLong("id"), rs.getString("name"), rs.getString("login_id"),
                        rs.getString("password_hash"),
                        rs.getBoolean("active") && "ACTIVE".equals(rs.getString("employment_status")),
                        rs.getString("location_code"), rs.getString("role_code"), rs.getString("permission_code")))
                .list();

        // 역할·권한 조인으로 여러 행이 생기므로 첫 행의 계정 정보와 중복을 제거한 권한 목록을 합친다.
        return rows.stream().findFirst().map(row -> {
            var roles = rows.stream().map(AccountRow::role).filter(Objects::nonNull).distinct().toList();
            var permissions = rows.stream().map(AccountRow::permission).filter(Objects::nonNull).distinct().toList();
            var locations = Optional.ofNullable(row.location()).stream().toList();
            return new Account(row.loginId(), row.passwordHash(), row.enabled(), row.employeeId(), row.name(),
                    roles, locations, permissions);
        });
    }

    public record Account(String loginId, String passwordHash, boolean enabled, long employeeId, String displayName,
                          List<String> roles, List<String> locationCodes, List<String> permissions) {
    }

    private record AccountRow(long employeeId, String name, String loginId, String passwordHash,
                              boolean enabled, String location, String role, String permission) {
    }
}
