package com.soloerp.erp.employee.repository;

import java.util.List;
import java.util.Optional;

import com.soloerp.erp.employee.dto.PosAccess;
import com.soloerp.erp.employee.entity.Employee;
import com.soloerp.erp.employee.entity.EmployeeLoginAccount;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class EmployeeDirectory {
    private final EntityManager entities;
    private final JdbcClient jdbc;

    EmployeeDirectory(EntityManager entities, JdbcClient jdbc) {
        this.entities = entities;
        this.jdbc = jdbc;
    }

    public Employee addEmployee(Employee employee) {
        entities.persist(employee);
        return employee;
    }

    // 같은 사원에 대한 계정 발급과 역할 변경을 트랜잭션 안에서 직렬화한다.
    public Optional<Employee> lockEmployee(long id) {
        return Optional.ofNullable(entities.find(Employee.class, id, LockModeType.PESSIMISTIC_WRITE));
    }

    public void addAccount(EmployeeLoginAccount account) {
        entities.persist(account);
    }

    public Optional<Long> department(long id) {
        return jdbc.sql("SELECT id FROM department WHERE id = :id").param("id", id).query(Long.class).optional();
    }

    public Optional<Long> location(String code) {
        return jdbc.sql("SELECT id FROM location WHERE code = :code AND active = true")
                .param("code", code).query(Long.class).optional();
    }

    public String locationCode(Long id) {
        return id == null ? null : jdbc.sql("SELECT code FROM location WHERE id = :id")
                .param("id", id).query(String.class).single();
    }

    public boolean hasActiveAdministrator(long employeeId, String roleCode) {
        return jdbc.sql("""
                SELECT COUNT(*)
                FROM employee e
                JOIN user_account a ON a.employee_id = e.id
                JOIN employee_role er ON er.employee_id = e.id
                JOIN `role` r ON r.id = er.role_id
                WHERE e.id = :employeeId AND e.employment_status = 'ACTIVE' AND a.active = true
                    AND r.code = :roleCode
                """).param("employeeId", employeeId).param("roleCode", roleCode).query(Long.class).single() > 0;
    }

    // 타 매장 직원이나 비활성 장소의 기록은 조회 범위에 포함하지 않는다.
    public Optional<PosAccess> posMembership(String employeeCode, String locationCode) {
        return jdbc.sql("""
                SELECT e.code,e.employment_status,l.code AS store_code
                FROM employee e JOIN location l ON l.id=e.location_id
                WHERE e.code=:employee AND l.code=:location AND l.type='STORE' AND l.active=true
                """).param("employee", employeeCode).param("location", locationCode)
                .query((r, n) -> new PosAccess(r.getString("code"), r.getString("employment_status"),
                        r.getString("store_code"))).optional();
    }

    public boolean hasEmployeeCode(String code) {
        return jdbc.sql("SELECT COUNT(*) FROM employee WHERE code = :code")
                .param("code", code).query(Long.class).single() > 0;
    }

    public boolean hasAccount(long employeeId, String loginId) {
        return jdbc.sql("SELECT COUNT(*) FROM user_account WHERE employee_id = :employeeId OR login_id = :loginId")
                .param("employeeId", employeeId).param("loginId", loginId).query(Long.class).single() > 0;
    }

    public List<Long> findRoleIds(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT id FROM `role` WHERE id IN (:ids)")
                .param("ids", ids).query(Long.class).list();
    }

    // 사원 행을 잠근 뒤 교체하므로 중간 상태가 커밋되거나 두 요청의 목록이 섞이지 않는다.
    public void replaceRoles(long employeeId, List<Long> roles) {
        jdbc.sql("DELETE FROM employee_role WHERE employee_id = :employeeId").param("employeeId", employeeId).update();
        for (var roleId : roles) {
            jdbc.sql("INSERT INTO employee_role (employee_id, role_id) VALUES (:employeeId, :roleId)")
                    .param("employeeId", employeeId).param("roleId", roleId).update();
        }
    }

    // 관리자 역할 행을 잠가 동시에 시작한 초기화가 관리자 계정을 중복 발급하지 않게 한다.
    public long lockBootstrapRole(String code) {
        jdbc.sql("""
                INSERT INTO `role` (code, name) VALUES (:code, '본사 관리자')
                ON DUPLICATE KEY UPDATE id = id
                """).param("code", code).update();
        return jdbc.sql("SELECT id FROM `role` WHERE code = :code FOR UPDATE")
                .param("code", code).query(Long.class).single();
    }

    public boolean roleIsAssigned(long role) {
        return jdbc.sql("SELECT COUNT(*) FROM employee_role WHERE role_id = :role")
                .param("role", role).query(Long.class).single() > 0;
    }
}
