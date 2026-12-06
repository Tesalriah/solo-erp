package com.soloerp.erp.employee.service;

import java.util.List;
import java.util.UUID;

import com.soloerp.erp.audit.repository.AuditLog;
import com.soloerp.erp.employee.dto.AccountCreate;
import com.soloerp.erp.employee.dto.AccountResponse;
import com.soloerp.erp.employee.dto.EmployeeCreate;
import com.soloerp.erp.employee.dto.EmployeeResponse;
import com.soloerp.erp.employee.dto.RoleAssignment;
import com.soloerp.erp.employee.entity.Employee;
import com.soloerp.erp.employee.entity.EmployeeLoginAccount;
import com.soloerp.erp.employee.repository.EmployeeDirectory;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EmployeeAdministration {
    public static final String ADMIN_ROLE = "HQ_ADMIN";

    private final EmployeeDirectory directory;
    private final PasswordEncoder passwords;
    private final AuditLog audit;

    EmployeeAdministration(EmployeeDirectory directory, PasswordEncoder passwords, AuditLog audit) {
        this.directory = directory;
        this.passwords = passwords;
        this.audit = audit;
    }

    @Transactional
    public EmployeeResponse create(EmployeeCreate input, String actor, String traceId) {
        requireCurrentAdmin(actor);
        Long departmentId = input.departmentId() == null ? null : directory.department(internalId(input.departmentId()))
                .orElseThrow(() -> invalid("존재하는 부서를 지정해 주세요."));
        Long locationId = input.locationId() == null ? null : directory.location(input.locationId())
                .orElseThrow(() -> invalid("활성 상태인 소속 장소를 지정해 주세요."));
        if (directory.hasEmployeeCode(input.employeeCode())) {
            throw duplicate("이미 사용 중인 사번입니다.");
        }
        var employee = directory.addEmployee(new Employee(input.employeeCode(), input.name(), departmentId, locationId));
        audit.recordSuccess("EMPLOYEE", actor, "EMPLOYEE_CREATE", "EMPLOYEE", employee.id().toString(), traceId);
        return response(employee, List.of());
    }

    @Transactional
    public AccountResponse issueAccount(String id, AccountCreate input, String actor, String traceId) {
        requireCurrentAdmin(actor);
        var employee = requireEmployee(id);
        if (directory.hasAccount(employee.id(), input.loginId())) {
            throw duplicate("이미 발급된 사원 계정이거나 사용 중인 로그인 아이디입니다.");
        }
        directory.addAccount(new EmployeeLoginAccount(employee.id(), input.loginId(), passwords.encode(input.password())));
        // 감사 이력에는 요청자와 대상 사원 ID만 기록한다.
        audit.recordSuccess("EMPLOYEE", actor, "EMPLOYEE_ACCOUNT_CREATE", "EMPLOYEE", employee.id().toString(), traceId);
        return new AccountResponse(idOf(employee.id()), input.loginId(), true);
    }

    @Transactional
    public EmployeeResponse assignRoles(String id, RoleAssignment input, String actor, String traceId) {
        requireCurrentAdmin(actor);
        var employee = requireEmployee(id);
        var roleIds = input.roleIds().stream().map(EmployeeAdministration::internalId).toList();
        if (roleIds.stream().distinct().count() != roleIds.size()) {
            throw invalid("역할은 중복해서 지정할 수 없습니다.");
        }
        if (directory.findRoleIds(roleIds).size() != roleIds.size()) {
            throw new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "지정한 역할을 찾을 수 없습니다.");
        }
        directory.replaceRoles(employee.id(), roleIds);
        audit.recordSuccess("EMPLOYEE", actor, "EMPLOYEE_ROLES_SET", "EMPLOYEE", employee.id().toString(), traceId);
        return response(employee, roleIds);
    }

    @Transactional
    public void prepareInitialAdmin(String loginId, String password) {
        if (loginId.isBlank() || loginId.length() > 160 || password.isBlank() || password.length() > 128) {
            throw new IllegalArgumentException("최초 관리자 로그인 아이디와 비밀번호 설정을 확인해 주세요.");
        }
        long role = directory.lockBootstrapRole(ADMIN_ROLE);
        if (directory.roleIsAssigned(role)) {
            return;
        }
        var employee = directory.addEmployee(new Employee("BOOTSTRAP-HQ-ADMIN", "초기 본사 관리자", null, null));
        directory.addAccount(new EmployeeLoginAccount(employee.id(), loginId, passwords.encode(password)));
        directory.replaceRoles(employee.id(), List.of(role));
        audit.recordSuccess("SYSTEM", "LOCAL_BOOTSTRAP", "INITIAL_ADMIN_CREATE", "EMPLOYEE", employee.id().toString(), UUID.randomUUID().toString());
    }

    private void requireCurrentAdmin(String actor) {
        // 이미 로그인한 사용자의 역할이 회수된 경우에도 관리자 요청을 차단한다.
        if (!directory.hasActiveAdministrator(internalId(actor), ADMIN_ROLE)) {
            throw new AccessDeniedException("본사 관리자 권한이 필요합니다.");
        }
    }

    private Employee requireEmployee(String id) {
        return directory.lockEmployee(internalId(id))
                .orElseThrow(() -> new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "사원을 찾을 수 없습니다."));
    }

    private EmployeeResponse response(Employee employee, List<Long> roleIds) {
        return new EmployeeResponse(idOf(employee.id()), employee.code(), employee.name(), idOf(employee.departmentId()),
                directory.locationCode(employee.locationId()), employee.employmentStatus(),
                roleIds.stream().map(EmployeeAdministration::idOf).toList());
    }

    private static long internalId(String value) {
        try {
            long id = Long.parseLong(value);
            if (id > 0 && Long.toString(id).equals(value)) {
                return id;
            }
        } catch (NumberFormatException ignored) {
            // 숫자 범위를 벗어난 식별자도 같은 입력 오류로 처리한다.
        }
        throw invalid("식별자는 양의 정수를 문자열로 입력해 주세요.");
    }

    private static String idOf(Long id) {
        return id == null ? null : id.toString();
    }

    private static ApiProblem invalid(String message) {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }

    private static ApiProblem duplicate(String message) {
        return new ApiProblem(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE", message);
    }
}
