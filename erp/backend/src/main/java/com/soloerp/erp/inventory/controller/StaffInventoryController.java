package com.soloerp.erp.inventory.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.dto.InventoryQuery;
import com.soloerp.erp.inventory.dto.SafetyStock;
import com.soloerp.erp.inventory.dto.StaffStock;
import com.soloerp.erp.inventory.service.StaffInventory;

import com.soloerp.erp.web.TraceIdFilter;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(path = "/api/v1/admin/inventories", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "')")
public class StaffInventoryController {
    private final StaffInventory inventory;

    StaffInventoryController(StaffInventory inventory) {
        this.inventory = inventory;
    }

    // 현재 소속 장소에서 SKU와 안전재고 조건으로 목록을 조회한다.
    @GetMapping
    public Page<StaffStock> list(@RequestParam(required = false) String locationId,
                                @RequestParam(required = false) String skuId,
                                @RequestParam(required = false) String lowStockOnly,
                                @RequestParam(required = false) String page,
                                @RequestParam(required = false) String size,
                                @AuthenticationPrincipal StaffPrincipal staff) {
        return inventory.list(InventoryQuery.from(locationId, skuId, lowStockOnly, page, size), staff.session().employeeId());
    }

    // 장소 코드와 SKU 코드가 모두 일치하는 재고의 수량과 보류 상태를 조회한다.
    @GetMapping("/{locationId}/{skuId}")
    public StaffStock detail(@PathVariable String locationId, @PathVariable String skuId,
                             @AuthenticationPrincipal StaffPrincipal staff) {
        return inventory.detail(locationId, skuId, staff.session().employeeId());
    }

    // 담당 장소의 안전재고 기준만 변경하고 최신 수량을 반환한다.
    @PutMapping(path = "/{locationId}/{skuId}/safety-stock", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "') and hasAuthority('PERMISSION_"
            + StaffInventory.SAFETY_STOCK_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = SafetyStock.class)))
    public StaffStock setSafetyStock(@PathVariable String locationId, @PathVariable String skuId,
                                     @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                                     HttpServletResponse response) {
        return inventory.setSafetyStock(locationId, skuId, SafetyStock.from(body).safetyStockQuantity(),
                staff.session().employeeId(), response.getHeader(TraceIdFilter.TRACE_HEADER));
    }
}
