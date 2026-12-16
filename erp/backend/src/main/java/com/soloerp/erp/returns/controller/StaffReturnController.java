package com.soloerp.erp.returns.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.returns.dto.Inspection;
import com.soloerp.erp.returns.dto.IntegratedReturn;
import com.soloerp.erp.returns.service.StaffReturns;
import com.soloerp.erp.web.TraceIdFilter;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(path = "/api/v1/admin/returns", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAuthority('PERMISSION_inventory:read')")
public class StaffReturnController {
    private final StaffReturns returns;

    StaffReturnController(StaffReturns returns) {
        this.returns = returns;
    }

    // 현재 담당 장소의 반품을 채널과 상태로 조회한다.
    @GetMapping
    public Page<IntegratedReturn> list(@AuthenticationPrincipal StaffPrincipal staff,
                                      @RequestParam(required = false) String locationId,
                                      @RequestParam(required = false) String sourceSystem,
                                      @RequestParam(required = false) String status,
                                      @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        return returns.list(staff.session().employeeId(), locationId, sourceSystem, status, Search.from(null, page, size));
    }

    // 담당 장소의 반품과 품목별 요청·검수 결과를 조회한다.
    @GetMapping("/{id}")
    public IntegratedReturn detail(@AuthenticationPrincipal StaffPrincipal staff, @PathVariable String id) {
        return returns.detail(staff.session().employeeId(), id);
    }

    // 권한 있는 직원이 정상·불량 수량과 재고 이력을 함께 확정한다.
    @PostMapping(path = "/{id}/inspections", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('PERMISSION_inventory:read') and hasAuthority('PERMISSION_inventory:return-inspect')")
    public IntegratedReturn inspect(@AuthenticationPrincipal StaffPrincipal staff, @PathVariable String id,
                                    @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                    @RequestBody JsonNode body, HttpServletResponse response) {
        return returns.inspect(staff.session().employeeId(), id, key, Inspection.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }
}
