package com.soloerp.erp.inventory.service;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.dto.InventoryQuery;
import com.soloerp.erp.inventory.dto.StaffStock;
import com.soloerp.erp.inventory.repository.StaffInventoryRepository;
import com.soloerp.erp.inventory.repository.StaffInventoryRepository.Assignment;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class StaffInventory {
    public static final String READ_PERMISSION = "inventory:read";

    private final StaffInventoryRepository inventory;

    StaffInventory(StaffInventoryRepository inventory) {
        this.inventory = inventory;
    }

    public Page<StaffStock> list(InventoryQuery query, String employeeId) {
        var assignment = requireAssignment(employeeId, query.locationId());
        var rows = inventory.list(assignment.locationId(), query);
        var page = query.page();
        return new Page<>(rows.stream().limit(page.size()).toList(), page.page(), page.size(), rows.size() > page.size());
    }

    public StaffStock detail(String locationId, String skuId, String employeeId) {
        var assignment = requireAssignment(employeeId, CatalogInput.code(locationId, "locationId"));
        return inventory.detail(assignment.locationId(), CatalogInput.code(skuId, "skuId"))
                .orElseThrow(() -> new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "해당 장소의 SKU 재고를 찾을 수 없습니다."));
    }

    private Assignment requireAssignment(String employeeId, String requestedLocation) {
        var assignment = inventory.assignment(Long.parseLong(employeeId), READ_PERMISSION)
                .orElseThrow(() -> new AccessDeniedException("담당 장소 재고 조회 권한이 필요합니다."));
        // 장소가 명시되면 소속 코드와 대조한다. SQL의 모든 재고 조회에도 확인한 내부 장소 ID를 전달한다.
        if (requestedLocation != null && !assignment.code().equalsIgnoreCase(requestedLocation)) {
            throw new AccessDeniedException("담당 장소의 재고만 조회할 수 있습니다.");
        }
        return assignment;
    }
}
