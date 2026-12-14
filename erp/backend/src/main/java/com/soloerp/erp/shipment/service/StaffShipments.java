package com.soloerp.erp.shipment.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import com.soloerp.erp.idempotency.repository.OperationMemos;
import com.soloerp.erp.audit.repository.AuditLog;
import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.repository.StockHistoryRepository;
import com.soloerp.erp.inventory.service.InventoryWrites;
import com.soloerp.erp.inventory.service.StaffInventory;
import com.soloerp.erp.inventory.service.StaffLocationAccess;
import com.soloerp.erp.reservation.repository.ReservationRepository;
import com.soloerp.erp.sales.repository.SaleRepository;
import com.soloerp.erp.shipment.dto.Shipment;
import com.soloerp.erp.shipment.repository.ShipmentRepository;
import com.soloerp.erp.shipment.repository.ShipmentRepository.Line;
import com.soloerp.erp.shipment.repository.ShipmentRepository.Row;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
public class StaffShipments {
    public static final String SHIP_PERMISSION = "inventory:ship";
    private static final String CONFIRM = "SHIPMENT_CONFIRM";

    private final StaffLocationAccess locations;
    private final ShipmentRepository shipments;
    private final OperationMemos memos;
    private final StockHistoryRepository history;
    private final ReservationRepository reservations;
    private final SaleRepository sales;
    private final InventoryWrites writes;
    private final AuditLog audit;
    private final ObjectMapper json;

    StaffShipments(StaffLocationAccess locations, ShipmentRepository shipments, ReservationRepository reservations,
                   SaleRepository sales, InventoryWrites writes, AuditLog audit, ObjectMapper json, OperationMemos memos, StockHistoryRepository history) {
        this.locations = locations;
        this.shipments = shipments;
        this.reservations = reservations;
        this.sales = sales;
        this.memos = memos;
        this.history = history;
        this.writes = writes;
        this.audit = audit;
        this.json = json;
    }

    public Shipment confirm(String employeeId, String key, String reservationCode, String traceId) {
        return writes.transact(() -> confirmOnce(employeeId, InventoryWrites.key(key), reservationCode, traceId));
    }

    private Shipment confirmOnce(String employeeId, String key, String reservationCode, String traceId) {
        var location = locations.require(employeeId, null, StaffInventory.READ_PERMISSION, SHIP_PERMISSION);
        // Shop 취소와 같은 예약 행에서 선점한 트랜잭션만 유효 상태를 변경할 수 있다.
        var reservation = reservations.byCode("SHOP", reservationCode, true)
                .orElseThrow(() -> conflict("출고할 온라인 예약을 확인해 주세요."));
        if (reservation.locationId() != location.locationId()) {
            throw new AccessDeniedException("담당 장소의 주문만 출고할 수 있습니다.");
        }

        String source = "ERP_STAFF_" + employeeId;
        String hash = writes.hash(reservation.code());
        var memo = memos.lockMemo(source, CONFIRM, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), Shipment.class);
        }
        var existing = shipments.forReservation(reservation.id());
        if (existing.isPresent()) {
            var row = existing.get();
            if (row.code() == null || row.confirmedAt() == null) {
                throw conflict("이 예약의 기존 출고 상태를 확인해 주세요.");
            }
            return complete(source, key, row);
        }
        if (!"CONFIRMED".equals(reservation.status())) {
            throw conflict("결제 확정된 예약만 출고할 수 있습니다.");
        }

        long employee = Long.parseLong(employeeId);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var lines = reservations.lines(List.of(reservation.id()));
        if (lines.isEmpty() || !sales.markShipped(reservation.id(), now)) {
            throw conflict("확정 판매와 예약 품목을 확인해 주세요.");
        }
        String code = "SHP-" + UUID.randomUUID();
        shipments.insert(code, reservation.id(), location.locationId(), employee, now);
        var row = shipments.forReservation(reservation.id()).orElseThrow(StaffShipments::missing);
        shipments.copyLines(row.id(), reservation.id());
        for (var line : lines) {
            if (!reservations.consume(line.inventoryId(), line.quantity())) {
                throw conflict("출고할 수 있는 예약 수량이 부족합니다.");
            }
            history.record(line.inventoryId(), "SHOP_SHIPMENT_CONSUMED", code, -line.quantity(), -line.quantity(), employee);
        }
        reservations.changeStatus(reservation.id(), "CONSUMED");
        audit.recordSuccess("EMPLOYEE", employeeId, CONFIRM, "SHIPMENT", code, traceId);
        return complete(source, key, row);
    }

    private Shipment complete(String source, String key, Row row) {
        var shipment = details(row);
        memos.complete(source, CONFIRM, key, 201, json.writeValueAsString(shipment));
        return shipment;
    }

    @Transactional(readOnly = true)
    public Page<Shipment> list(String employeeId, String locationCode, String reservationCode, Search page) {
        var location = locations.require(employeeId, CatalogInput.code(locationCode, "locationId"),
                StaffInventory.READ_PERMISSION);
        var rows = shipments.list(location.locationId(), CatalogInput.code(reservationCode, "reservationId"), page);
        var visible = rows.stream().limit(page.size()).toList();
        var lines = shipments.lines(visible.stream().map(Row::id).toList()).stream()
                .collect(Collectors.groupingBy(Line::shipmentId, Collectors.mapping(Line::item, Collectors.toList())));
        var items = visible.stream().map(row -> row.response(lines.getOrDefault(row.id(), List.of()))).toList();
        return new Page<>(items, page.page(), page.size(), rows.size() > page.size());
    }

    @Transactional(readOnly = true)
    public Shipment detail(String employeeId, String code) {
        var location = locations.require(employeeId, null, StaffInventory.READ_PERMISSION);
        return shipments.detail(location.locationId(), CatalogInput.code(code, "shipmentId"))
                .map(this::details).orElseThrow(StaffShipments::missing);
    }

    private Shipment details(Row row) {
        return row.response(shipments.lines(List.of(row.id())).stream().map(Line::item).toList());
    }

    private static ApiProblem conflict(String message) {
        return new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", message);
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "출고를 찾을 수 없습니다.");
    }
}
