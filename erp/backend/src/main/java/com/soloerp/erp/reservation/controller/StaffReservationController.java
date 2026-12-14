package com.soloerp.erp.reservation.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.service.StaffInventory;
import com.soloerp.erp.reservation.dto.ReservationResponse;
import com.soloerp.erp.reservation.service.StaffReservations;

import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/admin/inventory-reservations", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "')")
public class StaffReservationController {
    private final StaffReservations reservations;

    StaffReservationController(StaffReservations reservations) {
        this.reservations = reservations;
    }

    // 담당 장소의 예약을 최신순으로 조회하고 상태와 원거래 식별자로 필터링한다.
    @GetMapping
    public Page<ReservationResponse> list(@RequestParam(required = false) String locationId,
                                          @RequestParam(required = false) String status,
                                          @RequestParam(required = false) String externalTransactionId,
                                          @RequestParam(required = false) String page,
                                          @RequestParam(required = false) String size,
                                          @AuthenticationPrincipal StaffPrincipal staff) {
        return reservations.list(staff.session().employeeId(), locationId, status, externalTransactionId,
                Search.from(null, page, size));
    }

    // 현재 배정된 장소의 공개 예약 코드로 상태와 품목을 조회한다.
    @GetMapping("/{reservationId}")
    public ReservationResponse detail(@PathVariable String reservationId, @AuthenticationPrincipal StaffPrincipal staff) {
        return reservations.detail(staff.session().employeeId(), reservationId);
    }
}
