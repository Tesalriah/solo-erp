package com.soloerp.erp.inventory.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.dto.StockHistory;
import com.soloerp.erp.inventory.dto.StockHistoryQuery;
import com.soloerp.erp.inventory.service.StaffInventory;

import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/admin/inventory-history", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "')")
public class StaffStockHistoryController {
    private final StaffInventory inventory;

    StaffStockHistoryController(StaffInventory inventory) {
        this.inventory = inventory;
    }

    // 현재 담당 장소의 기록을 SKU, 거래 참조와 변경 시각으로 검색한다.
    @GetMapping
    public Page<StockHistory> list(@RequestParam(required = false) String locationId,
                                   @RequestParam(required = false) String skuId,
                                   @RequestParam(required = false) String referenceId,
                                   @RequestParam(required = false) String from,
                                   @RequestParam(required = false) String to,
                                   @RequestParam(required = false) String page,
                                   @RequestParam(required = false) String size,
                                   @AuthenticationPrincipal StaffPrincipal staff) {
        return inventory.history(StockHistoryQuery.from(locationId, skuId, referenceId, from, to, page, size),
                staff.session().employeeId());
    }
}
