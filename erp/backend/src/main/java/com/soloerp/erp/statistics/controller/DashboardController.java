package com.soloerp.erp.statistics.controller;

import java.time.LocalDate;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.employee.repository.EmployeeDirectory;
import com.soloerp.erp.employee.service.EmployeeAdministration;
import com.soloerp.erp.inventory.service.StaffInventory;
import com.soloerp.erp.inventory.service.StaffLocationAccess;
import com.soloerp.erp.statistics.dto.Dashboard;
import com.soloerp.erp.statistics.dto.SalesStatisticsQuery;
import com.soloerp.erp.statistics.repository.DashboardRepository;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DashboardController {
    private final EmployeeDirectory staff;
    private final StaffLocationAccess locations;
    private final DashboardRepository dashboard;

    DashboardController(EmployeeDirectory staff, StaffLocationAccess locations, DashboardRepository dashboard) {
        this.staff = staff;
        this.locations = locations;
        this.dashboard = dashboard;
    }

    // 본사 관리자는 전사 또는 선택 장소를, 재고 담당자는 현재 소속 장소를 본다.
    @GetMapping(path = "/api/v1/statistics/dashboard", produces = MediaType.APPLICATION_JSON_VALUE)
    public Dashboard dashboard(@AuthenticationPrincipal StaffPrincipal employee,
                               @RequestParam(required = false) String locationId) {
        String place = CatalogInput.code(locationId, "locationId");
        String employeeId = employee.session().employeeId();
        if (staff.hasActiveAdministrator(Long.parseLong(employeeId), EmployeeAdministration.ADMIN_ROLE)) {
            if (place != null && !dashboard.exists(place)) {
                throw new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "장소를 찾을 수 없습니다.");
            }
        } else {
            place = locations.require(employeeId, place, StaffInventory.READ_PERMISSION).code();
        }
        return dashboard.snapshot(LocalDate.now(SalesStatisticsQuery.SEOUL), place);
    }
}
