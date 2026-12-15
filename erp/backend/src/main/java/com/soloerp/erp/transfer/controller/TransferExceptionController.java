package com.soloerp.erp.transfer.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.service.StaffInventory;
import com.soloerp.erp.transfer.dto.TransferDecision;
import com.soloerp.erp.transfer.dto.TransferException;
import com.soloerp.erp.transfer.dto.TransferExceptionCreate;
import com.soloerp.erp.transfer.service.StockTransfers;
import com.soloerp.erp.transfer.service.TransferExceptions;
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
@RequestMapping(path = "/api/v1/stock-transfers/{id}/exceptions", produces = MediaType.APPLICATION_JSON_VALUE)
public class TransferExceptionController {
    private final TransferExceptions exceptions;

    TransferExceptionController(TransferExceptions exceptions) {
        this.exceptions = exceptions;
    }

    // 출발지 또는 도착지에 배정된 담당 직원만 이동 예외 이력을 읽는다.
    @GetMapping
    @PreAuthorize("hasAnyAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "', 'PERMISSION_"
            + StockTransfers.APPROVE_PERMISSION + "', 'PERMISSION_" + TransferExceptions.APPROVE_PERMISSION + "')")
    public Page<TransferException> list(@PathVariable String id, @RequestParam(required = false) String page,
                                        @RequestParam(required = false) String size, @AuthenticationPrincipal StaffPrincipal staff) {
        return exceptions.list(staff.session().employeeId(), id, Search.from(null, page, size));
    }

    // 도착 담당자가 발견한 초과 또는 손실을 승인 대상으로 제출한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "') and hasAuthority('PERMISSION_"
            + TransferExceptions.REQUEST_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = TransferExceptionCreate.class)))
    public TransferException request(@PathVariable String id, @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                     @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                                     HttpServletResponse response) {
        return exceptions.request(staff.session().employeeId(), id, key, TransferExceptionCreate.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 별도의 승인자가 조정 승인 또는 반려를 확정한다.
    @PostMapping(path = "/{exceptionId}/decisions", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('PERMISSION_" + TransferExceptions.APPROVE_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = TransferDecision.class)))
    public TransferException decide(@PathVariable String id, @PathVariable String exceptionId,
                                    @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                    @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                                    HttpServletResponse response) {
        return exceptions.decide(staff.session().employeeId(), id, exceptionId, key, TransferDecision.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }
}
