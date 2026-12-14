package com.soloerp.erp.location.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.LocationCreate;
import com.soloerp.erp.catalog.dto.CatalogInput.RefEdit;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.employee.service.EmployeeAdministration;
import com.soloerp.erp.location.dto.LocationResponse;
import com.soloerp.erp.location.service.LocationAdministration;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(path = "/api/v1/admin/locations", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('" + EmployeeAdministration.ADMIN_ROLE + "')")
public class LocationController {
    private final LocationAdministration locations;

    LocationController(LocationAdministration locations) {
        this.locations = locations;
    }

    // 이름과 코드로 장소를 검색한다.
    @GetMapping
    public Page<LocationResponse> list(@RequestParam(required = false) String q,
                                        @RequestParam(required = false) String page,
                                        @RequestParam(required = false) String size,
                                        @AuthenticationPrincipal StaffPrincipal staff) {
        return locations.list(Search.from(q, page, size), staff.session().employeeId());
    }

    // 공개 장소 코드로 유형과 활성 상태를 조회한다.
    @GetMapping("/{id}")
    public LocationResponse detail(@PathVariable String id, @AuthenticationPrincipal StaffPrincipal staff) {
        return locations.get(id, staff.session().employeeId());
    }

    // 이후 재고와 사원 소속 업무에서 사용할 장소를 등록한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = LocationCreate.class)))
    @ResponseStatus(HttpStatus.CREATED)
    public LocationResponse create(@RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                                   HttpServletResponse response) {
        return locations.create(LocationCreate.from(body), staff.session().employeeId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 장소의 코드와 유형을 유지하면서 이름이나 활성 상태를 변경한다.
    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = RefEdit.class)))
    public LocationResponse edit(@PathVariable String id, @RequestBody JsonNode body,
                                 @AuthenticationPrincipal StaffPrincipal staff, HttpServletResponse response) {
        return locations.edit(id, RefEdit.from(body), staff.session().employeeId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }
}
