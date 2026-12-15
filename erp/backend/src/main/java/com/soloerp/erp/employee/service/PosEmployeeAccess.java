package com.soloerp.erp.employee.service;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.employee.dto.PosAccess;
import com.soloerp.erp.employee.repository.EmployeeDirectory;
import com.soloerp.erp.integrationauth.security.ChannelAccess;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

@Service
public class PosEmployeeAccess {
    private final EmployeeDirectory employees;

    PosEmployeeAccess(EmployeeDirectory employees) {
        this.employees = employees;
    }

    public PosAccess lookup(Jwt client, String employeeCode, String locationId) {
        if (!"POS".equals(client.getClaimAsString("source_system"))) {
            throw new AccessDeniedException("POS 직원 조회에는 POS 서비스 자격증명이 필요합니다.");
        }
        if (locationId == null) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "locationId를 입력해 주세요.");
        }
        String store = ChannelAccess.requireLocation(client, CatalogInput.code(locationId, "locationId"));
        String code = CatalogInput.code(employeeCode, "employeeCode");
        PosAccess membership;
        try {
            membership = employees.posMembership(code, store).orElseThrow(() ->
                    new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "해당 매장의 직원 정보를 찾을 수 없습니다."));
        } catch (DataAccessResourceFailureException unavailable) {
            throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "잠시 후 직원 소속을 다시 확인해 주세요.");
        }

        // POS 로그인 계정과 역할은 POS가 확인한다. ERP는 현재 재직과 활성 매장 소속만 제공한다.
        if (!"ACTIVE".equals(membership.employmentStatus())) {
            throw new AccessDeniedException("현재 재직 상태로는 매장 업무를 진행할 수 없습니다.");
        }
        return membership;
    }
}
