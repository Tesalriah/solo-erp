package com.soloerp.erp.stockcount.service;

import java.util.ArrayList;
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
import com.soloerp.erp.stockcount.dto.CountCreate;
import com.soloerp.erp.stockcount.dto.StockCount;
import com.soloerp.erp.stockcount.repository.StockCountRepository;
import com.soloerp.erp.stockcount.repository.StockCountRepository.AdjustmentLine;
import com.soloerp.erp.stockcount.repository.StockCountRepository.Line;
import com.soloerp.erp.stockcount.repository.StockCountRepository.Row;
import com.soloerp.erp.web.ApiProblem;
import com.soloerp.erp.web.WorkflowDecision;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
public class StockCounts {
    public static final String COUNT_PERMISSION = "inventory:count";
    public static final String APPROVE_PERMISSION = "inventory:count-approve";
    private static final String DECIDE = "STOCK_COUNT_DECISION";
    private static final String CREATE = "STOCK_COUNT_CREATE";
    private static final Set<String> STATUSES = Set.of("PENDING_APPROVAL", "ON_HOLD", "APPROVED", "REJECTED");

    private final StaffLocationAccess locations;
    private final StockCountRepository counts;
    private final StaffInventoryRepository stock;
    private final StockHistoryRepository history;
    private final OperationMemos memos;
    private final InventoryWrites hashes;
    private final AuditLog audit;
    private final ObjectMapper json;

    StockCounts(StaffLocationAccess locations, StockCountRepository counts, StaffInventoryRepository stock,
                StockHistoryRepository history, OperationMemos memos, InventoryWrites hashes, AuditLog audit,
                ObjectMapper json) {
        this.locations = locations;
        this.counts = counts;
        this.stock = stock;
        this.history = history;
        this.memos = memos;
        this.hashes = hashes;
        this.audit = audit;
        this.json = json;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockCount create(String employeeId, String token, CountCreate input, String traceId) {
        var assigned = locations.require(employeeId, input.locationId(), StaffInventory.READ_PERMISSION, COUNT_PERMISSION);
        var normalized = new CountCreate(input.countRequestId(), assigned.code(), input.reason(), input.items());
        long employee = Long.parseLong(employeeId);
        String scope = "ERP_STAFF_" + employeeId;
        String key = InventoryWrites.key(token);
        String hash = hashes.hash(normalized);
        var memo = memos.lockMemo(scope, CREATE, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), StockCount.class);
        }
        var row = counts.byRequest(employee, normalized.countRequestId())
                .orElseGet(() -> register(assigned.locationId(), employee, normalized, hash, traceId));
        InventoryWrites.verifyHash(hash, row.hash());
        var result = details(row);
        memos.complete(scope, CREATE, key, 201, json.writeValueAsString(result));
        return result;
    }

    private Row register(long location, long employee, CountCreate input, String hash, String traceId) {
        if (!counts.activeLocation(location)) {
            throw conflict("활성 장소에서만 실사를 등록할 수 있습니다.");
        }
        var quantities = input.items().stream().collect(Collectors.toMap(CountCreate.Item::skuId, CountCreate.Item::countedQuantity));
        var variants = counts.variants(List.copyOf(quantities.keySet()));
        if (variants.size() != quantities.size()) {
            throw conflict("실사할 수 있는 활성 SKU를 확인해 주세요.");
        }
        String code = "CNT-" + UUID.randomUUID();
        counts.tryAdd(code, location, employee, input.countRequestId(), hash, input.reason());
        var row = counts.byRequest(employee, input.countRequestId()).orElseThrow(StockCounts::missing);
        if (!code.equals(row.code())) {
            return row;
        }

        boolean hasConflict = false;
        for (var variant : variants) {
            int counted = quantities.get(variant.sku().toUpperCase(Locale.ROOT));
            long inventory = stock.ensureStock(variant.id(), location);
            var before = counts.snapshot(inventory);
            boolean blocked = counted < before.reserved();
            counts.addLine(row.id(), inventory, counted, before, blocked ? "실사 정상 수량이 현재 예약 수량보다 적습니다." : null);
            if (blocked) {
                hasConflict = true;
                if (!before.hold()) {
                    counts.hold(inventory);
                    history.record(inventory, "STOCK_COUNT_HOLD", code, 0, 0, employee);
                }
            }
        }
        if (hasConflict) {
            counts.setOnHold(row.id());
        }
        audit.recordSuccess("EMPLOYEE", Long.toString(employee), CREATE, "STOCK_COUNT", code, traceId, input.reason());
        return counts.detail(location, code).orElseThrow(StockCounts::missing);
    }

    public StockCount decide(String employeeId, String code, String token, WorkflowDecision decision, String traceId) {
        String key = InventoryWrites.key(token);
        var result = hashes.transact(() -> decideOnce(employeeId, code, key, decision, traceId));
        if (result.blocked()) {
            throw new ApiProblem(HttpStatus.CONFLICT, "RESERVATION_ON_HOLD", "현재 예약과 충돌해 실사 조정을 보류했습니다.");
        }
        return result.count();
    }

    private record DecisionResult(StockCount count, boolean blocked) {
    }

    private record Adjustment(AdjustmentLine line, int delta, long target, int reserved, boolean held) {
    }

    private DecisionResult decideOnce(String employeeId, String code, String key, WorkflowDecision decision, String traceId) {
        var site = locations.require(employeeId, null, APPROVE_PERMISSION);
        var row = counts.lock(site.locationId(), CatalogInput.code(code, "stockCountId")).orElseThrow(StockCounts::missing);
        long employee = Long.parseLong(employeeId);
        if (row.requester() == employee) {
            throw new AccessDeniedException("본인이 등록한 실사를 승인하거나 반려할 수 없습니다.");
        }
        String scope = "ERP_STAFF_" + employeeId;
        String hash = hashes.hash(List.of(employeeId, row.code(), decision));
        var memo = memos.lockMemo(scope, DECIDE, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return new DecisionResult(json.readValue(memo.result(), StockCount.class), false);
        }

        if (row.decisionHash() != null) {
            InventoryWrites.verifyHash(hash, row.decisionHash());
        } else {
            if (!"PENDING_APPROVAL".equals(row.status()) && !"ON_HOLD".equals(row.status())) {
                throw conflict("승인 대기 또는 보류 중인 실사만 처리할 수 있습니다.");
            }
            boolean approved = "APPROVE".equals(decision.action());
            if (approved) {
                if (!counts.activeLocation(site.locationId())) {
                    throw conflict("활성 장소에서만 실사를 조정할 수 있습니다.");
                }
                if (!applyAdjustment(row, employee)) {
                    memos.abandon(scope, DECIDE, key);
                    return new DecisionResult(null, true);
                }
            }
            counts.finish(row.id(), approved, employee, hash, decision.reason());
            audit.recordSuccess("EMPLOYEE", employeeId, "STOCK_COUNT_" + decision.action(), "STOCK_COUNT",
                    row.code(), traceId, decision.reason());
        }
        var output = details(counts.detail(site.locationId(), row.code()).orElseThrow(StockCounts::missing));
        memos.complete(scope, DECIDE, key, 200, json.writeValueAsString(output));
        return new DecisionResult(output, false);
    }

    private boolean applyAdjustment(Row row, long employee) {
        var lines = counts.adjustmentLines(row.id());
        var changes = new ArrayList<Adjustment>();
        for (var line : lines) {
            var snapshot = counts.snapshot(line.inventoryId());
            if (!counts.latest(line)) {
                throw conflict("더 최근에 등록된 품목 실사가 있습니다.");
            }
            int delta = line.counted() - line.book();
            // 실사 후 출고·입고는 장부에 이미 반영됐으므로 현재 장부에 실사 당시 차이만 더한다.
            long after = (long) snapshot.onHand() + delta;
            if (after > Integer.MAX_VALUE) {
                throw conflict("조정 후 정상재고가 지원하는 최대 수량을 초과합니다.");
            }
            changes.add(new Adjustment(line, delta, after, snapshot.reserved(), snapshot.hold()));
        }
        if (changes.isEmpty()) {
            throw conflict("조정할 실사 품목이 없습니다.");
        }

        var blocked = changes.stream().filter(change -> change.target() < change.reserved()).toList();
        if (!blocked.isEmpty()) {
            for (var change : blocked) {
                counts.recordConflict(change.line());
                if (!change.held()) {
                    counts.hold(change.line().inventoryId());
                    history.record(change.line().inventoryId(), "STOCK_COUNT_HOLD", row.code(), 0, 0, employee);
                }
            }
            counts.setOnHold(row.id());
            return false;
        }

        for (var change : changes) {
            counts.adjust(change.line(), (int) change.target(), change.delta());
            history.record(change.line().inventoryId(), "STOCK_COUNT_ADJUST", row.code(), change.delta(), 0, employee);
        }
        return true;
    }
    @Transactional(readOnly = true)
    public Page<StockCount> list(String employee, String location, String status, Search page) {
        var assigned = locations.requireAny(employee, CatalogInput.code(location, "locationId"), StaffInventory.READ_PERMISSION, APPROVE_PERMISSION);
        if (status != null && !STATUSES.contains(status)) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "실사 상태 값을 확인해 주세요.");
        }
        var rows = counts.list(assigned.locationId(), status, page);
        var visible = rows.stream().limit(page.size()).toList();
        var items = counts.lines(visible.stream().map(Row::id).toList()).stream()
                .collect(Collectors.groupingBy(Line::countId, Collectors.mapping(Line::item, Collectors.toList())));
        return new Page<>(visible.stream().map(row -> row.response(items.getOrDefault(row.id(), List.of()))).toList(),
                page.page(), page.size(), rows.size() > page.size());
    }

    @Transactional(readOnly = true)
    public StockCount detail(String employee, String code) {
        var assigned = locations.requireAny(employee, null, StaffInventory.READ_PERMISSION, APPROVE_PERMISSION);
        return counts.detail(assigned.locationId(), CatalogInput.code(code, "stockCountId"))
                .map(this::details).orElseThrow(StockCounts::missing);
    }

    private StockCount details(Row row) {
        return row.response(counts.lines(List.of(row.id())).stream().map(Line::item).toList());
    }

    private static ApiProblem conflict(String message) {
        return new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", message);
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "담당 장소에서 실사 결과를 찾을 수 없습니다.");
    }
}
