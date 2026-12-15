package com.soloerp.erp.stockcount.service;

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
import com.soloerp.erp.stockcount.repository.StockCountRepository.Line;
import com.soloerp.erp.stockcount.repository.StockCountRepository.Row;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
@Transactional(readOnly = true)
public class StockCounts {
    public static final String COUNT_PERMISSION = "inventory:count";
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

    public Page<StockCount> list(String employee, String location, String status, Search page) {
        var assigned = locations.require(employee, CatalogInput.code(location, "locationId"), StaffInventory.READ_PERMISSION);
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

    public StockCount detail(String employee, String code) {
        var assigned = locations.require(employee, null, StaffInventory.READ_PERMISSION);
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
