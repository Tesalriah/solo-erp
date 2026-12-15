package com.soloerp.erp.transfer.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.service.StaffInventory;
import com.soloerp.erp.transfer.dto.StockTransfer;
import com.soloerp.erp.transfer.dto.TransferArrival;
import com.soloerp.erp.transfer.dto.TransferCreate;
import com.soloerp.erp.transfer.dto.TransferDecision;
import com.soloerp.erp.transfer.dto.TransferDispatch;
import com.soloerp.erp.transfer.service.StockTransfers;
import com.soloerp.erp.web.TraceIdFilter;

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
@RequestMapping(path = "/api/v1/stock-transfers", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAnyAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "', 'PERMISSION_"
        + StockTransfers.APPROVE_PERMISSION + "')")
public class StockTransferController {
    private final StockTransfers transfers;

    StockTransferController(StockTransfers transfers) {
        this.transfers = transfers;
    }

    // 출발 장소의 담당자가 이동을 요청한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "') and hasAuthority('PERMISSION_"
            + StockTransfers.REQUEST_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = TransferCreate.class)))
    public StockTransfer request(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                                 @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                                 HttpServletResponse response) {
        return transfers.request(staff.session().employeeId(), key, TransferCreate.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 승인 권한을 받은 출발 장소 직원이 다른 직원의 요청을 검토한다.
    @PostMapping(path = "/{id}/decisions", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('PERMISSION_" + StockTransfers.APPROVE_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = TransferDecision.class)))
    public StockTransfer decide(@PathVariable String id, @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                                HttpServletResponse response) {
        return transfers.decide(staff.session().employeeId(), id, key, TransferDecision.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 출발지의 가용재고 차감과 이동 중 수량 전환을 함께 확정한다.
    @PostMapping(path = "/{id}/dispatches", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "') and hasAuthority('PERMISSION_"
            + StockTransfers.DISPATCH_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = TransferDispatch.class)))
    public StockTransfer dispatch(@PathVariable String id, @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                  @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                                  HttpServletResponse response) {
        return transfers.dispatch(staff.session().employeeId(), id, key, TransferDispatch.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 도착 장소 담당자의 실측과 입고, 남은 이동 수량을 함께 반영한다.
    @PostMapping(path = "/{id}/receipts", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "') and hasAuthority('PERMISSION_"
            + StockTransfers.ARRIVAL_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = TransferArrival.class)))
    public StockTransfer arrive(@PathVariable String id, @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                                HttpServletResponse response) {
        return transfers.arrive(staff.session().employeeId(), id, key, TransferArrival.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 담당 장소가 출발 또는 도착 장소인 이동을 조회한다.
    @GetMapping
    public Page<StockTransfer> list(@RequestParam(required = false) String locationId,
                                    @RequestParam(required = false) String status,
                                    @RequestParam(required = false) String page, @RequestParam(required = false) String size,
                                    @AuthenticationPrincipal StaffPrincipal staff) {
        return transfers.list(staff.session().employeeId(), locationId, status, Search.from(null, page, size));
    }

    // 공개 이동 번호와 담당 장소로 품목별 수량을 조회한다.
    @GetMapping("/{id}")
    public StockTransfer detail(@PathVariable String id, @AuthenticationPrincipal StaffPrincipal staff) {
        return transfers.detail(staff.session().employeeId(), id);
    }
}
