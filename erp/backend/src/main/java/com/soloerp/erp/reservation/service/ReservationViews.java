package com.soloerp.erp.reservation.service;

import java.util.List;
import java.util.stream.Collectors;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.reservation.dto.ReservationResponse;
import com.soloerp.erp.reservation.repository.ReservationRepository;
import com.soloerp.erp.reservation.repository.ReservationRepository.Line;
import com.soloerp.erp.reservation.repository.ReservationRepository.Row;

import org.springframework.stereotype.Component;

@Component
class ReservationViews {
    private final ReservationRepository repo;

    ReservationViews(ReservationRepository repo) {
        this.repo = repo;
    }

    ReservationResponse detail(Row row) {
        return response(row, repo.lines(List.of(row.id())));
    }

    // 목록에 포함되는 예약의 모든 품목을 한 번에 조회한다.
    Page<ReservationResponse> page(List<Row> rows, Search page) {
        var visible = rows.stream().limit(page.size()).toList();
        var lines = repo.lines(visible.stream().map(Row::id).toList()).stream()
                .collect(Collectors.groupingBy(Line::reservationId));
        var items = visible.stream().map(row -> response(row, lines.getOrDefault(row.id(), List.of()))).toList();
        return new Page<>(items, page.page(), page.size(), rows.size() > page.size());
    }

    private static ReservationResponse response(Row row, List<Line> lines) {
        return new ReservationResponse(row.code(), row.requestId(), row.externalId(), row.locationCode(), row.status(),
                lines.stream().map(line -> new ReservationResponse.Line(line.skuCode(), line.quantity())).toList(),
                row.createdAt(), row.expiresAt());
    }
}
