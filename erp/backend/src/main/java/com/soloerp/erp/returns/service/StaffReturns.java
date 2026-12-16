package com.soloerp.erp.returns.service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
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
import com.soloerp.erp.returns.dto.Inspection;
import com.soloerp.erp.returns.dto.IntegratedReturn;
import com.soloerp.erp.returns.repository.ReturnRepository;
import com.soloerp.erp.returns.repository.ReturnRepository.Row;
import com.soloerp.erp.returns.repository.ReturnRepository.Target;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
public class StaffReturns {
    private static final String INSPECT = "RETURN_INSPECT";
    private static final String PERMISSION = "inventory:return-inspect";
    private static final Set<String> STATUSES = Set.of("REQUESTED", "INSPECTED", "REJECTED", "REFUND_PENDING", "REFUNDED");
    private static final Set<String> SOURCES = Set.of("POS", "SHOP");

    private final StaffLocationAccess locations;
    private final ReturnRepository returns;
    private final StaffInventoryRepository stock;
    private final StockHistoryRepository history;
    private final AuditLog audit;
    private final InventoryWrites writes;
    private final OperationMemos memos;
    private final ObjectMapper json;

    StaffReturns(StaffLocationAccess locations, ReturnRepository returns, StaffInventoryRepository stock,
                 StockHistoryRepository history, AuditLog audit, InventoryWrites writes, OperationMemos memos,
                 ObjectMapper json) {
        this.locations = locations;
        this.returns = returns;
        this.stock = stock;
        this.history = history;
        this.audit = audit;
        this.writes = writes;
        this.memos = memos;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public Page<IntegratedReturn> list(String employeeId, String location, String source, String status, Search page) {
        var place = locations.require(employeeId, CatalogInput.code(location, "locationId"), StaffInventory.READ_PERMISSION);
        if ((source != null && !SOURCES.contains(source)) || (status != null && !STATUSES.contains(status))) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "반품 채널과 상태를 확인해 주세요.");
        }
        var rows = returns.staffList(place.locationId(), source, status, page);
        return new Page<>(returns.details(rows.stream().limit(page.size()).toList()), page.page(), page.size(),
                rows.size() > page.size());
    }

    @Transactional(readOnly = true)
    public IntegratedReturn detail(String employeeId, String reference) {
        var place = locations.require(employeeId, null, StaffInventory.READ_PERMISSION);
        return returns.staffReturn(place.locationId(), ChannelReturns.identifier(reference), false)
                .map(returns::detail).orElseThrow(StaffReturns::missing);
    }

    public IntegratedReturn inspect(String employeeId, String reference, String headerKey, Inspection input, String traceId) {
        var key = InventoryWrites.key(headerKey);
        var id = ChannelReturns.identifier(reference);
        return writes.transact(() -> inspect(employeeId, id, key, input, traceId));
    }

    private IntegratedReturn inspect(String employeeId, long id, String key, Inspection input, String traceId) {
        var place = locations.require(employeeId, null, StaffInventory.READ_PERMISSION, PERMISSION);
        var row = returns.staffReturn(place.locationId(), id, true).orElseThrow(StaffReturns::missing);
        String source = "ERP_STAFF_" + employeeId;
        String hash = writes.hash(new Request(id, input));
        var memo = memos.lockMemo(source, INSPECT, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), IntegratedReturn.class);
        }
        if ("REQUESTED".equals(row.status())) {
            apply(row, input, place.locationId(), Long.parseLong(employeeId), hash, traceId);
        } else {
            InventoryWrites.verifyHash(hash, returns.inspectionHash(id).orElse(""));
        }
        var result = returns.staffReturn(place.locationId(), id, false).map(returns::detail).orElseThrow(StaffReturns::missing);
        memos.complete(source, INSPECT, key, 200, json.writeValueAsString(result));
        return result;
    }

    private void apply(Row row, Inspection input, long locationId, long employee, String hash, String traceId) {
        var targets = returns.inspectionTargets(row.id());
        var requested = targets.stream().collect(Collectors.toMap(target -> normalized(target.externalItemId()), Function.identity()));
        var accepted = input.items().stream().collect(Collectors.toMap(Inspection.Line::externalItemId, Function.identity()));
        for (var entry : accepted.entrySet()) {
            var target = requested.get(entry.getKey());
            var line = entry.getValue();
            if (target == null || (long) line.normalQuantity() + line.defectiveQuantity() > target.requestedQuantity()) {
                throw new ApiProblem(HttpStatus.CONFLICT, "QUANTITY_LIMIT_EXCEEDED", "반품 요청 품목과 남은 검수량을 확인해 주세요.");
            }
        }
        String reference = "RET-" + row.id();
        // SKU의 내부 ID 순서대로 잠가 다른 재고 작업과의 경합을 줄인다.
        var applied = applyInventory(targets, accepted, locationId, employee, reference);
        returns.finishInspection(row.id(), employee, input.note(), hash, applied ? "INSPECTED" : "REJECTED");
        audit.recordSuccess("EMPLOYEE", Long.toString(employee), INSPECT, "SALES_RETURN", reference, traceId);
    }

    private boolean applyInventory(List<Target> targets, Map<String, Inspection.Line> accepted,
                                   long location, long employee, String reference) {
        boolean applied = false;
        for (var target : targets) {
            var line = accepted.get(normalized(target.externalItemId()));
            if (line == null || (line.normalQuantity() == 0 && line.defectiveQuantity() == 0)) {
                continue;
            }
            long inventory = stock.ensureStock(target.variantId(), location);
            if (!stock.addReturned(inventory, line.normalQuantity(), line.defectiveQuantity())) {
                throw new ApiProblem(HttpStatus.CONFLICT, "QUANTITY_LIMIT_EXCEEDED", "검수 후 정상·불량 재고가 최대 수량을 초과합니다.");
            }
            returns.inspectLine(target.returnItemId(), line.normalQuantity(), line.defectiveQuantity());
            history.record(inventory, INSPECT, reference, line.normalQuantity(), 0, line.defectiveQuantity(), employee);
            applied = true;
        }
        return applied;
    }

    private static String normalized(String code) {
        return code.toUpperCase(Locale.ROOT);
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "담당 장소의 반품을 찾을 수 없습니다.");
    }

    private record Request(long id, Inspection inspection) {
    }
}
