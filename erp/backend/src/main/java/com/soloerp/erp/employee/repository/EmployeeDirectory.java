package com.soloerp.erp.employee.repository;

import java.util.Optional;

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

    // 같은 사원에 대한 계정 발급을 트랜잭션 안에서 직렬화한다.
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

    public boolean hasEmployeeCode(String code) {
        return jdbc.sql("SELECT COUNT(*) FROM employee WHERE code = :code")
                .param("code", code).query(Long.class).single() > 0;
    }

    public boolean hasAccount(long employeeId, String loginId) {
        return jdbc.sql("SELECT COUNT(*) FROM user_account WHERE employee_id = :employeeId OR login_id = :loginId")
                .param("employeeId", employeeId).param("loginId", loginId).query(Long.class).single() > 0;
    }

    public void audit(String actorType, String actor, String operation, long target, String traceId) {
        jdbc.sql("""
                INSERT INTO audit_log
                    (actor_type, actor_identifier, operation, target_type, target_identifier,
                     trace_id, result, occurred_at)
                VALUES (:actorType, :actor, :operation, 'EMPLOYEE', :target, :traceId, 'SUCCESS', UTC_TIMESTAMP(6))
                """).param("actorType", actorType).param("actor", actor).param("operation", operation)
                .param("target", Long.toString(target)).param("traceId", traceId).update();
    }
}
