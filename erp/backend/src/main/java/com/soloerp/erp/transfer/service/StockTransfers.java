package com.soloerp.erp.transfer.service;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.soloerp.erp.audit.repository.AuditLog;
import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.idempotency.repository.OperationMemos;
import com.soloerp.erp.inventory.repository.StaffInventoryRepository;
import com.soloerp.erp.inventory.repository.StockHistoryRepository;
import com.soloerp.erp.inventory.service.InventoryWrites;
import com.soloerp.erp.inventory.service.StaffInventory;
import com.soloerp.erp.inventory.service.StaffLocationAccess;
import com.soloerp.erp.transfer.dto.StockTransfer;
import com.soloerp.erp.transfer.dto.TransferArrival;
import com.soloerp.erp.transfer.dto.TransferCreate;
import com.soloerp.erp.transfer.dto.TransferDecision;
import com.soloerp.erp.transfer.dto.TransferDispatch;
import com.soloerp.erp.transfer.repository.TransferRepository;
import com.soloerp.erp.transfer.repository.TransferRepository.Row;
import com.soloerp.erp.transfer.repository.TransferRepository.TransferLine;
import com.soloerp.erp.transfer.repository.TransferRepository.Variant;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
@Transactional(readOnly = true)
public class StockTransfers {
    public static final String REQUEST_PERMISSION = "inventory:transfer";
    public static final String APPROVE_PERMISSION = "inventory:transfer-approve";
    public static final String DISPATCH_PERMISSION = "inventory:transfer-dispatch";
    public static final String ARRIVAL_PERMISSION = "inventory:transfer-receive";
    private static final String ARRIVAL = "TRANSFER_ARRIVAL";
    private static final String DISPATCH = "TRANSFER_DISPATCH";
    private static final String CREATE = "TRANSFER_REQUEST";
    private static final String DECIDE = "TRANSFER_DECISION";
    private static final Set<String> STATUSES = Set.of("REQUESTED", "APPROVED", "REJECTED", "IN_TRANSIT", "EXCEPTION", "COMPLETED");

    private final StaffLocationAccess locations;
    private final TransferRepository transfers;
    private final OperationMemos memos;
    private final InventoryWrites hashes;
    private final AuditLog audit;
    private final StockHistoryRepository history;
    private final StaffInventoryRepository stock;
    private final ObjectMapper json;

    StockTransfers(StaffLocationAccess locations, TransferRepository transfers, OperationMemos memos,
                   InventoryWrites hashes, AuditLog audit, StockHistoryRepository history, StaffInventoryRepository stock, ObjectMapper json) {
        this.locations = locations;
        this.transfers = transfers;
        this.memos = memos;
        this.hashes = hashes;
        this.audit = audit;
        this.history = history;
        this.stock = stock;
        this.json = json;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockTransfer request(String employeeId, String token, TransferCreate input, String traceId) {
        var assigned = locations.require(employeeId, input.sourceLocationId(), StaffInventory.READ_PERMISSION, REQUEST_PERMISSION);
        long employee = Long.parseLong(employeeId);
        String scope = "ERP_STAFF_" + employeeId;
        String key = InventoryWrites.key(token);
        String hash = hashes.hash(input);
        var memo = memos.lockMemo(scope, CREATE, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), StockTransfer.class);
        }
        var row = transfers.byRequest(employee, input.transferRequestId())
                .orElseGet(() -> insert(assigned.locationId(), employee, input, hash, traceId));
        InventoryWrites.verifyHash(hash, row.hash());
        var result = details(row);
        memos.complete(scope, CREATE, key, 201, json.writeValueAsString(result));
        return result;
    }

    private Row insert(long assigned, long employee, TransferCreate input, String hash, String traceId) {
        var source = transfers.activeLocation(input.sourceLocationId()).orElseThrow(() -> conflict("활성 출발 장소를 선택해 주세요."));
        var destination = transfers.activeLocation(input.destinationLocationId()).orElseThrow(() -> conflict("활성 도착 장소를 선택해 주세요."));
        if (source.id() != assigned || source.id() == destination.id()
                || !Set.of("WAREHOUSE", "STORE").contains(source.type()) || !"STORE".equals(destination.type())) {
            throw conflict("물류센터에서 매장으로 또는 매장 사이에서 이동을 요청할 수 있습니다.");
        }
        var skuCodes = input.items().stream().map(TransferCreate.Item::skuId).toList();
        var variants = transfers.activeVariants(skuCodes).stream().collect(Collectors.toMap(
                variant -> variant.sku().toUpperCase(Locale.ROOT), Variant::id));
        if (variants.size() != skuCodes.size()) {
            throw conflict("이동할 수 있는 활성 SKU를 확인해 주세요.");
        }
        String code = "TRF-" + UUID.randomUUID();
        transfers.tryAdd(code, source.id(), destination.id(), employee, input.transferRequestId(), hash);
        var row = transfers.byRequest(employee, input.transferRequestId()).orElseThrow(StockTransfers::missing);
        if (code.equals(row.code())) {
            input.items().forEach(item -> transfers.addLine(row.id(), variants.get(item.skuId()), item.quantity()));
            audit.recordSuccess("EMPLOYEE", Long.toString(employee), CREATE, "STOCK_TRANSFER", code, traceId);
        }
        return row;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockTransfer decide(String employeeId, String code, String token, TransferDecision decision, String traceId) {
        var assigned = locations.require(employeeId, null, APPROVE_PERMISSION);
        var row = transfers.lockSource(assigned.locationId(), CatalogInput.code(code, "transferId"))
                .orElseThrow(StockTransfers::missing);
        long employee = Long.parseLong(employeeId);
        if (employee == row.requestedBy()) {
            throw new AccessDeniedException("본인이 요청한 이동을 승인하거나 반려할 수 없습니다.");
        }
        String scope = "ERP_STAFF_" + employeeId;
        String key = InventoryWrites.key(token);
        String hash = hashes.hash(List.of(row.code(), decision));
        var memo = memos.lockMemo(scope, DECIDE, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), StockTransfer.class);
        }
        if (!"REQUESTED".equals(row.status())) {
            throw conflict("승인 대기 상태의 이동만 처리할 수 있습니다.");
        }
        // 승인 단계에는 재고를 예약하거나 차감하지 않는다.
        boolean approved = "APPROVE".equals(decision.action());
        transfers.decide(row.id(), approved, employee, decision.reason());
        audit.recordSuccess("EMPLOYEE", employeeId, "TRANSFER_" + decision.action(), "STOCK_TRANSFER",
                row.code(), traceId, decision.reason());
        var result = details(transfers.detail(assigned.locationId(), row.code()).orElseThrow(StockTransfers::missing));
        memos.complete(scope, DECIDE, key, 200, json.writeValueAsString(result));
        return result;
    }

    public StockTransfer dispatch(String employee, String code, String token, TransferDispatch input, String traceId) {
        String key = InventoryWrites.key(token);
        return hashes.transact(() -> dispatchOnce(employee, code, key, input, traceId));
    }

    private StockTransfer dispatchOnce(String employeeId, String code, String key, TransferDispatch input, String traceId) {
        var assigned = locations.require(employeeId, null, StaffInventory.READ_PERMISSION, DISPATCH_PERMISSION);
        var row = transfers.lockSource(assigned.locationId(), CatalogInput.code(code, "transferId"))
                .orElseThrow(StockTransfers::missing);
        String scope = "ERP_STAFF_" + employeeId;
        String hash = hashes.hash(List.of(row.code(), input));
        var memo = memos.lockMemo(scope, DISPATCH, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), StockTransfer.class);
        }

        // 발송 상태가 바뀌거나 멱등 응답이 정리된 뒤에도 이미 확정된 출고를 반복하지 않는다.
        if (row.dispatchHash() != null) {
            InventoryWrites.verifyHash(hash, row.dispatchHash());
        } else {
            if (!"APPROVED".equals(row.status())) {
                throw conflict("승인된 이동만 출고할 수 있습니다.");
            }
            if (transfers.activeLocation(row.sourceCode()).isEmpty()) {
                throw conflict("활성 출발 장소에서만 출고할 수 있습니다.");
            }
            applyDispatch(row, input, Long.parseLong(employeeId));
            transfers.markDispatched(row.id(), hash);
            audit.recordSuccess("EMPLOYEE", employeeId, DISPATCH, "STOCK_TRANSFER", row.code(), traceId);
        }

        var result = details(transfers.detail(assigned.locationId(), row.code()).orElseThrow(StockTransfers::missing));
        memos.complete(scope, DISPATCH, key, 200, json.writeValueAsString(result));
        return result;
    }

    private void applyDispatch(Row row, TransferDispatch input, long employee) {
        var quantities = input.items().stream().collect(Collectors.toMap(TransferCreate.Item::skuId, TransferCreate.Item::quantity));
        var lines = transfers.dispatchLines(row.id(), row.sourceId(), List.copyOf(quantities.keySet()));
        if (lines.size() != quantities.size()) {
            throw conflict("승인된 이동 품목만 출고할 수 있습니다.");
        }
        for (var line : lines) {
            int quantity = quantities.get(line.sku().toUpperCase(Locale.ROOT));
            if (quantity > line.requested()) {
                throw conflict("요청 수량을 초과하여 출고할 수 없습니다.");
            }
            if (line.inventoryId() == null || !transfers.removeAvailable(line.inventoryId(), quantity)) {
                throw new ApiProblem(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK", "출고할 가용재고가 부족합니다.");
            }
            transfers.recordDispatch(line.lineId(), quantity, employee);
            history.record(line.inventoryId(), DISPATCH, row.code(), -quantity, 0, employee);
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockTransfer arrive(String employeeId, String code, String token, TransferArrival input, String traceId) {
        var assigned = locations.require(employeeId, null, StaffInventory.READ_PERMISSION, ARRIVAL_PERMISSION);
        var row = transfers.lockDestination(assigned.locationId(), CatalogInput.code(code, "transferId"))
                .orElseThrow(StockTransfers::missing);
        String scope = "ERP_STAFF_" + employeeId;
        String key = InventoryWrites.key(token);
        String hash = hashes.hash(List.of(row.code(), input));
        var memo = memos.lockMemo(scope, ARRIVAL, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), StockTransfer.class);
        }

        var previous = transfers.arrival(row.id(), input.arrivalRequestId());
        if (previous.isPresent()) {
            InventoryWrites.verifyHash(hash, previous.get().hash());
        } else {
            if (!"IN_TRANSIT".equals(row.status()) && !"EXCEPTION".equals(row.status())) {
                throw conflict("출고되어 이동 중인 건만 입고할 수 있습니다.");
            }
            if (transfers.activeLocation(row.destinationCode()).isEmpty()) {
                throw conflict("활성 도착 장소에서만 입고할 수 있습니다.");
            }
            applyArrival(row, assigned.locationId(), input, hash, Long.parseLong(employeeId));
            audit.recordSuccess("EMPLOYEE", employeeId, ARRIVAL, "STOCK_TRANSFER", row.code(), traceId);
        }
        var output = details(transfers.detail(assigned.locationId(), row.code()).orElseThrow(StockTransfers::missing));
        memos.complete(scope, ARRIVAL, key, 200, json.writeValueAsString(output));
        return output;
    }

    private void applyArrival(Row row, long location, TransferArrival input, String hash, long employee) {
        var quantities = input.items().stream().collect(Collectors.toMap(TransferArrival.Item::skuId, TransferArrival.Item::observedQuantity));
        var lines = transfers.arrivalLines(row.id(), List.copyOf(quantities.keySet()));
        if (lines.size() != quantities.size()) {
            throw conflict("실제로 출고된 이동 품목만 입고할 수 있습니다.");
        }
        transfers.addArrival(row.id(), input.arrivalRequestId(), hash);
        var arrival = transfers.arrival(row.id(), input.arrivalRequestId()).orElseThrow(StockTransfers::missing);
        for (var line : lines) {
            int observed = quantities.get(line.sku().toUpperCase(Locale.ROOT));
            int confirmed = Math.min(line.remaining(), observed);
            // 초과 실측은 원장에 남기고 재고는 현재 이동량의 범위에서만 증가시킨다.
            if (confirmed > 0) {
                long inventoryId = stock.ensureStock(line.variantId(), location);
                if (!stock.addOnHand(inventoryId, confirmed)) {
                    throw conflict("입고 후 정상재고가 지원하는 최대 수량을 초과합니다.");
                }
                history.record(inventoryId, ARRIVAL, row.code(), confirmed, 0, employee);
            }
            transfers.recordArrival(arrival.id(), line.id(), observed, confirmed, employee);
        }
        transfers.refreshArrivalStatus(row.id());
    }

    public Page<StockTransfer> list(String employee, String location, String status, Search page) {
        var assigned = locations.requireAny(employee, CatalogInput.code(location, "locationId"), StaffInventory.READ_PERMISSION, APPROVE_PERMISSION);
        if (status != null && !STATUSES.contains(status)) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "재고 이동 상태 값을 확인해 주세요.");
        }
        var rows = transfers.list(assigned.locationId(), status, page);
        var visible = rows.stream().limit(page.size()).toList();
        var lines = transfers.lines(visible.stream().map(Row::id).toList()).stream().collect(
                Collectors.groupingBy(TransferLine::transferId, Collectors.mapping(TransferLine::item, Collectors.toList())));
        var items = visible.stream().map(row -> row.response(lines.getOrDefault(row.id(), List.of()))).toList();
        return new Page<>(items, page.page(), page.size(), rows.size() > page.size());
    }

    public StockTransfer detail(String employee, String code) {
        var assigned = locations.requireAny(employee, null, StaffInventory.READ_PERMISSION, APPROVE_PERMISSION);
        return transfers.detail(assigned.locationId(), CatalogInput.code(code, "transferId"))
                .map(this::details).orElseThrow(StockTransfers::missing);
    }

    private StockTransfer details(Row row) {
        return row.response(transfers.lines(List.of(row.id())).stream().map(TransferLine::item).toList());
    }

    private static ApiProblem conflict(String message) {
        return new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", message);
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND",
                "담당 장소에서 이동 내역을 찾을 수 없습니다.");
    }
}
