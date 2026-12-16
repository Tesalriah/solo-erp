package com.soloerp.erp.integrationops.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.catalog.repository.CatalogRepository;
import com.soloerp.erp.integrationops.dto.IntegrationQuery;
import com.soloerp.erp.integrationops.dto.IntegrationRecord;
import com.soloerp.erp.integrationops.repository.IntegrationLog;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/integration-attempts", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAuthority('PERMISSION_integration:read')")
public class IntegrationAttemptsController {
    private final IntegrationLog attempts;
    private final CatalogRepository permissions;

    IntegrationAttemptsController(IntegrationLog attempts, CatalogRepository permissions) {
        this.attempts = attempts;
        this.permissions = permissions;
    }

    // 운영자가 거래·추적 ID·상태·발생 시각으로 채널 연동 시도를 조회한다.
    @GetMapping
    public Page<IntegrationRecord> list(@AuthenticationPrincipal StaffPrincipal staff,
                                       @RequestParam(required = false) String transactionId,
                                       @RequestParam(required = false) String traceId,
                                       @RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                       @RequestParam(required = false) String status,
                                       @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        requireOperator(staff);
        var filter = IntegrationQuery.from(transactionId, traceId, status, from, to, page, size);
        var rows = attempts.list(filter);
        return new Page<>(rows.stream().limit(filter.page().size()).toList(),
                filter.page().page(), filter.page().size(), rows.size() > filter.page().size());
    }

    // 개별 시도 ID가 보존 기간 안에 있을 때만 결과를 반환한다.
    @GetMapping("/{id}")
    public IntegrationRecord detail(@AuthenticationPrincipal StaffPrincipal staff, @PathVariable String id) {
        requireOperator(staff);
        if (!id.matches("[1-9][0-9]{0,18}")) {
            throw missing();
        }
        try {
            return attempts.detail(Long.parseLong(id)).orElseThrow(IntegrationAttemptsController::missing);
        } catch (NumberFormatException invalid) {
            throw missing();
        }
    }

    private void requireOperator(StaffPrincipal staff) {
        if (!permissions.hasActivePermission(Long.parseLong(staff.session().employeeId()), "integration:read")) {
            throw new AccessDeniedException("현재 ERP 연동 조회 권한이 필요합니다.");
        }
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "보존 중인 연동 시도를 찾을 수 없습니다.");
    }
}
