package com.soloerp.erp.audit.controller;

import com.soloerp.erp.audit.dto.AuditQuery;
import com.soloerp.erp.audit.dto.AuditRecord;
import com.soloerp.erp.audit.repository.AuditLog;
import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.catalog.repository.CatalogRepository;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/audit-logs", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAuthority('PERMISSION_audit:read')")
public class AuditLogsController {
    private final AuditLog logs;
    private final CatalogRepository permissions;

    AuditLogsController(AuditLog logs, CatalogRepository permissions) {
        this.logs = logs;
        this.permissions = permissions;
    }

    // 감사 담당자가 업무 변경 이력을 주체, 작업, 대상, 추적 ID와 발생 기간으로 검색한다.
    @GetMapping
    public Page<AuditRecord> list(@AuthenticationPrincipal StaffPrincipal staff,
                                  @RequestParam(required = false) String actorId,
                                  @RequestParam(required = false) String operation,
                                  @RequestParam(required = false) String targetId,
                                  @RequestParam(required = false) String traceId,
                                  @RequestParam(required = false) String from,
                                  @RequestParam(required = false) String to,
                                  @RequestParam(required = false) String page,
                                  @RequestParam(required = false) String size) {
        if (!permissions.hasActivePermission(Long.parseLong(staff.session().employeeId()), "audit:read")) {
            throw new AccessDeniedException("현재 ERP 감사 조회 권한이 필요합니다.");
        }
        var query = AuditQuery.from(actorId, operation, targetId, traceId, from, to, page, size);
        var rows = logs.list(query);
        int pageSize = query.pagination().size();
        return new Page<>(rows.stream().limit(pageSize).toList(), query.pagination().page(), pageSize,
                rows.size() > pageSize);
    }
}
