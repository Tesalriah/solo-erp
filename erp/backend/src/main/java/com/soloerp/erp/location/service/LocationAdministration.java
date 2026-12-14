package com.soloerp.erp.location.service;

import com.soloerp.erp.audit.repository.AuditLog;
import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.LocationCreate;
import com.soloerp.erp.catalog.dto.CatalogInput.RefEdit;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.employee.repository.EmployeeDirectory;
import com.soloerp.erp.employee.service.EmployeeAdministration;
import com.soloerp.erp.location.dto.LocationResponse;
import com.soloerp.erp.location.entity.Location;
import com.soloerp.erp.location.repository.LocationRepository;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class LocationAdministration {
    private final LocationRepository locations;
    private final EmployeeDirectory employees;
    private final AuditLog audit;

    LocationAdministration(LocationRepository locations, EmployeeDirectory employees, AuditLog audit) {
        this.locations = locations;
        this.employees = employees;
        this.audit = audit;
    }

    public Page<LocationResponse> list(Search search, String actor) {
        requireAdministrator(actor);
        var rows = locations.list(search);
        var items = rows.stream().limit(search.size()).map(LocationAdministration::response).toList();
        return new Page<>(items, search.page(), search.size(), rows.size() > search.size());
    }

    public LocationResponse get(String code, String actor) {
        requireAdministrator(actor);
        return response(requireLocation(code, false));
    }

    @Transactional
    public LocationResponse create(LocationCreate input, String actor, String traceId) {
        requireAdministrator(actor);
        var location = new Location(input.code(), input.name(), input.type());
        locations.add(location);
        audit.recordSuccess("EMPLOYEE", actor, "LOCATION_CREATE", "LOCATION", location.code(), traceId);
        return response(location);
    }

    // 기존 장소 연결을 보호하기 위해 이름과 활성 상태만 부분 수정한다.
    @Transactional
    public LocationResponse edit(String code, RefEdit input, String actor, String traceId) {
        requireAdministrator(actor);
        var location = requireLocation(code, true);
        if (input.name() != null) {
            location.rename(input.name());
        }
        if (input.active() != null) {
            location.changeActive(input.active());
        }
        audit.recordSuccess("EMPLOYEE", actor, "LOCATION_UPDATE", "LOCATION", location.code(), traceId);
        return response(location);
    }

    private void requireAdministrator(String actor) {
        // 로그인 이후 역할이 회수되거나 계정이 비활성화된 경우에도 차단한다.
        if (!employees.hasActiveAdministrator(Long.parseLong(actor), EmployeeAdministration.ADMIN_ROLE)) {
            throw new AccessDeniedException("본사 관리자 권한이 필요합니다.");
        }
    }

    private Location requireLocation(String id, boolean forUpdate) {
        var location = locations.find(CatalogInput.code(id, "id"), forUpdate);
        if (location == null) {
            throw new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "장소를 찾을 수 없습니다.");
        }
        return location;
    }

    private static LocationResponse response(Location location) {
        return new LocationResponse(location.code(), location.code(), location.name(), location.type(), location.active());
    }
}
