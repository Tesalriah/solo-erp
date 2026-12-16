package com.soloerp.erp.statistics.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.repository.CatalogRepository;
import com.soloerp.erp.statistics.dto.SalesStatistics;
import com.soloerp.erp.statistics.dto.SalesStatisticsQuery;
import com.soloerp.erp.statistics.repository.SalesStatisticsRepository;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SalesStatisticsController {
    private static final String PERMISSION = "statistics:sales";
    private final CatalogRepository permissions;
    private final SalesStatisticsRepository statistics;

    SalesStatisticsController(CatalogRepository permissions, SalesStatisticsRepository statistics) {
        this.permissions = permissions;
        this.statistics = statistics;
    }

    // 전사 매출 조회 권한을 현재 계정에서도 확인하고 서울 영업일의 판매·완료 환불을 집계한다.
    @GetMapping(path = "/api/v1/statistics/sales", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('PERMISSION_" + PERMISSION + "')")
    public SalesStatistics list(@AuthenticationPrincipal StaffPrincipal staff,
                               @RequestParam(required = false) String from, @RequestParam(required = false) String to,
                               @RequestParam(required = false) String sourceSystem, @RequestParam(required = false) String locationId,
                               @RequestParam(required = false) String skuId, @RequestParam(required = false) String categoryId,
                               @RequestParam(required = false) String bucketBy) {
        if (!permissions.hasActivePermission(Long.parseLong(staff.session().employeeId()), PERMISSION)) {
            throw new AccessDeniedException("현재 전사 매출 통계 조회 권한이 필요합니다.");
        }
        var query = SalesStatisticsQuery.from(from, to, sourceSystem, locationId, skuId, categoryId, bucketBy);
        return new SalesStatistics(query.from(), query.to(), SalesStatisticsQuery.SEOUL.getId(), statistics.aggregate(query));
    }
}
