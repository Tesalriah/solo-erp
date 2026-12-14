package com.soloerp.erp.receipt.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.service.StaffInventory;
import com.soloerp.erp.receipt.dto.ReceivableOrder;
import com.soloerp.erp.receipt.dto.Receipt;
import com.soloerp.erp.receipt.dto.ReceiptCreate;
import com.soloerp.erp.receipt.service.StaffReceipts;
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
@RequestMapping(path = "/api/v1/receipts", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "')")
public class ReceiptController {
    private final StaffReceipts receipts;

    ReceiptController(StaffReceipts receipts) {
        this.receipts = receipts;
    }

    // 담당 장소의 발주 입고와 정상 보유수량을 같은 트랜잭션에서 확정한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "') and hasAuthority('PERMISSION_"
            + StaffReceipts.RECEIVE_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = ReceiptCreate.class)))
    public Receipt confirm(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                           @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                           HttpServletResponse response) {
        return receipts.confirm(staff.session().employeeId(), key, ReceiptCreate.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 입고 담당자에게 확정 발주의 품목 및 남은 수량만 표시한다.
    @GetMapping("/eligible-purchase-orders")
    @PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "') and hasAuthority('PERMISSION_"
            + StaffReceipts.RECEIVE_PERMISSION + "')")
    public Page<ReceivableOrder> receivable(@RequestParam(required = false) String purchaseOrderId,
                                           @RequestParam(required = false) String page,
                                           @RequestParam(required = false) String size,
                                           @AuthenticationPrincipal StaffPrincipal staff) {
        return receipts.receivable(staff.session().employeeId(), purchaseOrderId, Search.from(null, page, size));
    }

    // 장소 배정이 유효한 재고 담당자가 해당 장소의 입고를 발주 번호로 조회한다.
    @GetMapping
    public Page<Receipt> list(@RequestParam(required = false) String locationId,
                              @RequestParam(required = false) String purchaseOrderId,
                              @RequestParam(required = false) String page,
                              @RequestParam(required = false) String size,
                              @AuthenticationPrincipal StaffPrincipal staff) {
        return receipts.list(staff.session().employeeId(), locationId, purchaseOrderId, Search.from(null, page, size));
    }

    // 공개 입고 번호가 현재 담당 장소의 확정 입고에 속할 때만 반환한다.
    @GetMapping("/{id}")
    public Receipt detail(@PathVariable String id, @AuthenticationPrincipal StaffPrincipal staff) {
        return receipts.detail(staff.session().employeeId(), id);
    }
}
