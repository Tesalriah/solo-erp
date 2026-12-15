package com.soloerp.erp.employee.controller;

import com.soloerp.erp.employee.dto.PosAccess;
import com.soloerp.erp.employee.service.PosEmployeeAccess;

import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PosEmployeeAccessController {
    private final PosEmployeeAccess employees;

    PosEmployeeAccessController(PosEmployeeAccess employees) {
        this.employees = employees;
    }

    // 허용된 활성 매장의 현재 재직·소속만 POS 토큰으로 조회한다.
    @GetMapping(path = "/api/v1/employees/{employeeCode}/pos-access", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_pos-staff:read')")
    public PosAccess access(@PathVariable String employeeCode, @RequestParam(required = false) String locationId,
                            @AuthenticationPrincipal Jwt client) {
        return employees.lookup(client, employeeCode, locationId);
    }
}
