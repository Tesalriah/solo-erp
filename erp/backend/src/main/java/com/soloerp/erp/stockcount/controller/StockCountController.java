package com.soloerp.erp.stockcount.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.service.StaffInventory;
import com.soloerp.erp.stockcount.dto.CountCreate;
import com.soloerp.erp.stockcount.dto.StockCount;
import com.soloerp.erp.stockcount.service.StockCounts;
import com.soloerp.erp.web.TraceIdFilter;
import com.soloerp.erp.web.WorkflowDecision;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(path = "/api/v1/stock-counts", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAnyAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "', 'PERMISSION_"
        + StockCounts.APPROVE_PERMISSION + "')")
public class StockCountController {
    private final StockCounts counts;

    StockCountController(StockCounts counts) {
        this.counts = counts;
    }

    // 실측과 당시 장부 수량을 저장하고 충돌 품목의 신규 예약을 보류한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "') and hasAuthority('PERMISSION_"
            + StockCounts.COUNT_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = CountCreate.class)))
    public StockCount create(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                             @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                             HttpServletResponse response) {
        return counts.create(staff.session().employeeId(), key, CountCreate.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 같은 장소의 별도 승인자가 현재 예약량과 최신 실사를 확인해 조정한다.
    @PostMapping(path = "/{id}/decisions", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('PERMISSION_" + StockCounts.APPROVE_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = WorkflowDecision.class)))
    public StockCount decide(@PathVariable String id, @RequestHeader(name = "Idempotency-Key", required = false) String key,
                             @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                             HttpServletResponse response) {
        return counts.decide(staff.session().employeeId(), id, key, WorkflowDecision.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }
    // 담당 장소의 실사 결과를 상태별로 조회한다.
    @GetMapping
    public Page<StockCount> list(@RequestParam(required = false) String locationId,
                                 @RequestParam(required = false) String status,
                                 @RequestParam(required = false) String page,
                                 @RequestParam(required = false) String size,
                                 @AuthenticationPrincipal StaffPrincipal staff) {
        return counts.list(staff.session().employeeId(), locationId, status, Search.from(null, page, size));
    }

    // 현재 담당 장소에서 기록한 실사의 SKU별 수량을 조회한다.
    @GetMapping("/{id}")
    public StockCount detail(@PathVariable String id, @AuthenticationPrincipal StaffPrincipal staff) {
        return counts.detail(staff.session().employeeId(), id);
    }
}
