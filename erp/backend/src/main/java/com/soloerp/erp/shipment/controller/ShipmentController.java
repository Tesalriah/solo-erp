package com.soloerp.erp.shipment.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.service.StaffInventory;
import com.soloerp.erp.shipment.dto.Shipment;
import com.soloerp.erp.shipment.dto.ShipmentCreate;
import com.soloerp.erp.shipment.service.StaffShipments;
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
@RequestMapping(path = "/api/v1/shipments", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "')")
public class ShipmentController {
    private final StaffShipments shipments;

    ShipmentController(StaffShipments shipments) {
        this.shipments = shipments;
    }

    // 직원 세션으로 확인된 담당 장소에서 온라인 예약 전체를 출고한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERMISSION_" + StaffInventory.READ_PERMISSION + "') and hasAuthority('PERMISSION_"
            + StaffShipments.SHIP_PERMISSION + "')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = ShipmentCreate.class)))
    public Shipment confirm(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                            @RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                            HttpServletResponse response) {
        return shipments.confirm(staff.session().employeeId(), key, ShipmentCreate.from(body).reservationId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 담당 장소의 확정 출고를 조회하고 필요하면 공개 예약 코드로 좁힌다.
    @GetMapping
    public Page<Shipment> list(@RequestParam(required = false) String locationId,
                               @RequestParam(required = false) String reservationId,
                               @RequestParam(required = false) String page,
                               @RequestParam(required = false) String size,
                               @AuthenticationPrincipal StaffPrincipal staff) {
        return shipments.list(staff.session().employeeId(), locationId, reservationId, Search.from(null, page, size));
    }

    // 다른 장소의 출고 코드는 현재 담당자의 조회 범위에 포함하지 않는다.
    @GetMapping("/{id}")
    public Shipment detail(@PathVariable String id, @AuthenticationPrincipal StaffPrincipal staff) {
        return shipments.detail(staff.session().employeeId(), id);
    }
}
