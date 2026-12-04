package com.soloerp.erp.employee.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.employee.dto.AccountCreate;
import com.soloerp.erp.employee.dto.AccountResponse;
import com.soloerp.erp.employee.dto.EmployeeCreate;
import com.soloerp.erp.employee.dto.EmployeeResponse;
import com.soloerp.erp.employee.dto.RoleAssignment;
import com.soloerp.erp.employee.service.EmployeeAdministration;
import com.soloerp.erp.web.TraceIdFilter;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/admin/employees", consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('" + EmployeeAdministration.ADMIN_ROLE + "')")
public class EmployeeAdminController {
    private final EmployeeAdministration employees;

    EmployeeAdminController(EmployeeAdministration employees) {
        this.employees = employees;
    }

    // 선택한 부서와 장소에 사원을 등록하고, 이후 계정 발급에 사용할 사원 ID를 반환한다.
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EmployeeResponse create(@Valid @RequestBody EmployeeCreate input, @AuthenticationPrincipal StaffPrincipal staff,
                                   HttpServletResponse response) {
        return employees.create(input, staff.session().employeeId(), response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 사원에게 ERP 로그인 계정을 발급한다. 응답에는 계정 상태만 포함한다.
    @PostMapping("/{id}/account")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse issueAccount(@PathVariable String id, @Valid @RequestBody AccountCreate input,
                                        @AuthenticationPrincipal StaffPrincipal staff, HttpServletResponse response) {
        return employees.issueAccount(id, input, staff.session().employeeId(), response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 사원의 역할 전체를 요청 목록으로 교체한다.
    @PutMapping("/{id}/roles")
    public EmployeeResponse assignRoles(@PathVariable String id, @Valid @RequestBody RoleAssignment input,
                                        @AuthenticationPrincipal StaffPrincipal staff, HttpServletResponse response) {
        return employees.assignRoles(id, input, staff.session().employeeId(), response.getHeader(TraceIdFilter.TRACE_HEADER));
    }
}
