package com.soloerp.erp.reservation.service;

import java.util.Set;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.service.StaffInventory;
import com.soloerp.erp.inventory.service.StaffLocationAccess;
import com.soloerp.erp.reservation.dto.ReservationResponse;
import com.soloerp.erp.reservation.repository.ReservationRepository;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class StaffReservations {
    private static final Set<String> STATUSES = Set.of("ACTIVE", "CONFIRMED", "CONSUMED", "RELEASED", "EXPIRED");

    private final StaffLocationAccess locations;
    private final ReservationRepository repo;
    private final ReservationViews views;

    StaffReservations(StaffLocationAccess locations, ReservationRepository repo, ReservationViews views) {
        this.locations = locations;
        this.repo = repo;
        this.views = views;
    }

    public Page<ReservationResponse> list(String employeeId, String locationCode, String status, String externalId,
                                          Search page) {
        var assigned = locations.require(employeeId, CatalogInput.code(locationCode, "locationId"),
                StaffInventory.READ_PERMISSION);
        if (status != null && !STATUSES.contains(status)) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "유효한 예약 상태를 입력해 주세요.");
        }
        return views.page(repo.staffList(assigned.locationId(), status,
                CatalogInput.code(externalId, "externalTransactionId"), page), page);
    }

    public ReservationResponse detail(String employeeId, String code) {
        var assigned = locations.require(employeeId, null, StaffInventory.READ_PERMISSION);
        // 타 장소 예약의 식별자로 해당 예약의 존재를 확인할 수 없게 한다.
        return repo.staffDetail(assigned.locationId(), CatalogInput.code(code, "reservationId"))
                .map(views::detail)
                .orElseThrow(() -> new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "예약을 찾을 수 없습니다."));
    }
}
