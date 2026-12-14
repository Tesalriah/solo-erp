package com.soloerp.erp.inventory.service;

import com.soloerp.erp.audit.repository.AuditLog;
import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.dto.InventoryQuery;
import com.soloerp.erp.inventory.dto.StaffStock;
import com.soloerp.erp.inventory.dto.StockHistory;
import com.soloerp.erp.inventory.dto.StockHistoryQuery;
import com.soloerp.erp.inventory.repository.StaffInventoryRepository;
import com.soloerp.erp.inventory.repository.StockHistoryRepository;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class StaffInventory {
    public static final String READ_PERMISSION = "inventory:read";
    public static final String SAFETY_STOCK_PERMISSION = "inventory:safety-stock";

    private final StaffInventoryRepository inventory;
    private final AuditLog audit;
    private final StockHistoryRepository history;
    private final StaffLocationAccess locations;

    StaffInventory(StaffInventoryRepository inventory, AuditLog audit, StaffLocationAccess locations,
                   StockHistoryRepository history) {
        this.inventory = inventory;
        this.audit = audit;
        this.locations = locations;
        this.history = history;
    }

    public Page<StaffStock> list(InventoryQuery query, String employeeId) {
        var assignment = locations.require(employeeId, query.locationId(), READ_PERMISSION);
        var rows = inventory.list(assignment.locationId(), query);
        var page = query.page();
        return new Page<>(rows.stream().limit(page.size()).toList(), page.page(), page.size(), rows.size() > page.size());
    }

    public Page<StockHistory> history(StockHistoryQuery query, String employeeId) {
        var assignment = locations.require(employeeId, query.locationId(), READ_PERMISSION);
        var rows = history.list(assignment.locationId(), query);
        var page = query.page();
        return new Page<>(rows.stream().limit(page.size()).toList(), page.page(), page.size(), rows.size() > page.size());
    }

    public StaffStock detail(String locationId, String skuId, String employeeId) {
        var assignment = locations.require(employeeId, CatalogInput.code(locationId, "locationId"), READ_PERMISSION);
        return inventory.detail(assignment.locationId(), CatalogInput.code(skuId, "skuId"))
                .orElseThrow(StaffInventory::missingStock);
    }

    // 같은 기준값 요청은 성공으로 처리하되 변경과 감사 기록은 반복하지 않는다.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StaffStock setSafetyStock(String locationId, String skuId, int quantity, String employeeId, String traceId) {
        var assignment = locations.require(employeeId, CatalogInput.code(locationId, "locationId"),
                READ_PERMISSION, SAFETY_STOCK_PERMISSION);
        String code = CatalogInput.code(skuId, "skuId");
        var row = inventory.lockSafetyStock(assignment.locationId(), code).orElseThrow(StaffInventory::missingStock);
        if (row.quantity() != quantity) {
            inventory.updateSafetyStock(row.id(), quantity);
            audit.recordSuccess("EMPLOYEE", employeeId, "SAFETY_STOCK_UPDATE", "INVENTORY", Long.toString(row.id()),
                    traceId, "안전재고 기준 변경 " + row.quantity() + " → " + quantity);
        }
        return inventory.detail(assignment.locationId(), code).orElseThrow(StaffInventory::missingStock);
    }

    private static ApiProblem missingStock() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "해당 장소의 SKU 재고를 찾을 수 없습니다.");
    }
}
