package com.soloerp.erp.purchase.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.purchase.dto.PurchaseAction;
import com.soloerp.erp.purchase.dto.PurchaseCreate;
import com.soloerp.erp.purchase.dto.PurchaseEdit;
import com.soloerp.erp.purchase.dto.PurchaseOrder;
import com.soloerp.erp.purchase.service.PurchaseOrders;
import com.soloerp.erp.web.TraceIdFilter;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
@RequestMapping(path = "/api/v1/purchase-orders", produces = MediaType.APPLICATION_JSON_VALUE)
public class PurchaseOrderController {
    private final PurchaseOrders purchases;

    PurchaseOrderController(PurchaseOrders purchases) {
        this.purchases = purchases;
    }

    // 승인 요청 전 초안과 전체 품목을 같은 트랜잭션에서 작성한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('PERMISSION_" + PurchaseOrders.MANAGE_PERMISSION + "')")
    @ResponseStatus(HttpStatus.CREATED)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = PurchaseCreate.class)))
    public PurchaseOrder create(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                                @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                                HttpServletResponse response) {
        return purchases.create(staff.session().employeeId(), key, PurchaseCreate.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 구매 담당자가 거래처와 진행 상태로 발주서를 검색한다.
    @GetMapping
    @PreAuthorize("hasAnyAuthority('PERMISSION_" + PurchaseOrders.MANAGE_PERMISSION + "', 'PERMISSION_"
            + PurchaseOrders.APPROVE_PERMISSION + "')")
    public Page<PurchaseOrder> list(@RequestParam(required = false) String supplierId,
                                    @RequestParam(required = false) String status,
                                    @RequestParam(required = false) String page,
                                    @RequestParam(required = false) String size,
                                    @AuthenticationPrincipal StaffPrincipal staff) {
        return purchases.list(staff.session().employeeId(), supplierId, status, Search.from(null, page, size));
    }

    // 공개 발주 번호로 품목별 발주·입고·취소 수량과 잔량을 조회한다.
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('PERMISSION_" + PurchaseOrders.MANAGE_PERMISSION + "', 'PERMISSION_"
            + PurchaseOrders.APPROVE_PERMISSION + "')")
    public PurchaseOrder detail(@PathVariable String id, @AuthenticationPrincipal StaffPrincipal staff) {
        return purchases.detail(staff.session().employeeId(), id);
    }

    // 승인 요청 전에만 거래처와 발주 품목을 편집한다.
    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('PERMISSION_" + PurchaseOrders.MANAGE_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = PurchaseEdit.class)))
    public PurchaseOrder edit(@PathVariable String id, @RequestBody JsonNode body,
                              @AuthenticationPrincipal StaffPrincipal staff, HttpServletResponse response) {
        return purchases.edit(staff.session().employeeId(), id, PurchaseEdit.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 행위별 권한·현재 상태·요청자 분리는 서비스에서 잠긴 발주서를 기준으로 검증한다.
    @PostMapping(path = "/{id}/actions", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyAuthority('PERMISSION_" + PurchaseOrders.MANAGE_PERMISSION + "', 'PERMISSION_"
            + PurchaseOrders.APPROVE_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = PurchaseAction.class)))
    public PurchaseOrder act(@PathVariable String id,
                             @RequestHeader(name = "Idempotency-Key", required = false) String key,
                             @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                             HttpServletResponse response) {
        return purchases.act(staff.session().employeeId(), id, key, PurchaseAction.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }
}
