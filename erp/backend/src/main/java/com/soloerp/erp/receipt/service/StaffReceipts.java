package com.soloerp.erp.receipt.service;

import java.util.List;
import java.util.Map;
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
import com.soloerp.erp.purchase.repository.PurchaseRepository;
import com.soloerp.erp.receipt.dto.ReceivableOrder;
import com.soloerp.erp.receipt.dto.Receipt;
import com.soloerp.erp.receipt.dto.ReceiptCreate;
import com.soloerp.erp.receipt.repository.ReceiptRepository;
import com.soloerp.erp.receipt.repository.ReceiptRepository.Line;
import com.soloerp.erp.receipt.repository.ReceiptRepository.Row;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
@Transactional(readOnly = true)
public class StaffReceipts {
    public static final String RECEIVE_PERMISSION = "inventory:receive";
    private static final String CONFIRM = "RECEIPT_CONFIRM";
    private final StaffLocationAccess locations;
    private final PurchaseRepository purchases;
    private final ReceiptRepository receipts;
    private final OperationMemos memos;
    private final InventoryWrites hashes;
    private final StockHistoryRepository history;
    private final StaffInventoryRepository stock;
    private final AuditLog audit;
    private final ObjectMapper json;

    StaffReceipts(StaffLocationAccess locations, PurchaseRepository purchases, ReceiptRepository receipts,
                  OperationMemos memos, InventoryWrites hashes, StockHistoryRepository history, StaffInventoryRepository stock, AuditLog audit,
                  ObjectMapper json) {
        this.locations = locations;
        this.purchases = purchases;
        this.receipts = receipts;
        this.memos = memos;
        this.hashes = hashes;
        this.history = history;
        this.stock = stock;
        this.audit = audit;
        this.json = json;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Receipt confirm(String employeeId, String headerKey, ReceiptCreate input, String traceId) {
        var place = locations.require(employeeId, input.locationId(), StaffInventory.READ_PERMISSION, RECEIVE_PERMISSION);
        String source = "ERP_STAFF_" + employeeId;
        String key = InventoryWrites.key(headerKey);
        var normalized = new ReceiptCreate(input.receiptRequestId(), input.purchaseOrderId(), place.code(), input.items());
        String hash = hashes.hash(normalized);
        var memo = memos.lockMemo(source, CONFIRM, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), Receipt.class);
        }

        long employee = Long.parseLong(employeeId);
        var existing = receipts.byRequest(employee, normalized.receiptRequestId());
        var row = existing.orElseGet(() -> create(employee, place.locationId(), normalized, hash, traceId));
        InventoryWrites.verifyHash(hash, row.hash());
        if (row.locationId() != place.locationId()) {
            throw new AccessDeniedException("현재 담당 장소의 입고 결과만 조회할 수 있습니다.");
        }
        var output = details(row);
        memos.complete(source, CONFIRM, key, 201, json.writeValueAsString(output));
        return output;
    }

    private Row create(long employee, long location, ReceiptCreate input, String hash, String traceId) {
        // 잔량 취소가 사용하는 발주 헤더 잠금으로 취소와 입고의 수량 기준을 일치시킨다.
        var purchase = purchases.lockByCode(input.purchaseOrderId())
                .orElseThrow(() -> conflict("입고할 발주서를 확인해 주세요."));
        var repeated = receipts.byRequest(employee, input.receiptRequestId());
        if (repeated.isPresent()) {
            return repeated.get();
        }
        if (!"CONFIRMED".equals(purchase.status()) && !"PARTIALLY_RECEIVED".equals(purchase.status())) {
            throw conflict("확정 또는 부분 입고된 발주만 추가 입고할 수 있습니다.");
        }
        if (!receipts.activeLocation(location)) {
            throw conflict("활성 장소에서만 입고를 확정할 수 있습니다.");
        }

        var quantities = input.items().stream().collect(Collectors.toMap(
                item -> Long.parseLong(item.purchaseItemId()), Receipt.Line::quantity));
        var targets = purchases.receiptTargets(purchase.id(), List.copyOf(quantities.keySet()));
        if (targets.size() != quantities.size()) {
            throw conflict("입고 품목이 이 발주에 포함되어 있는지 확인해 주세요.");
        }

        String code = "REC-" + UUID.randomUUID();
        receipts.tryCreate(code, purchase.id(), location, employee, input.receiptRequestId(), hash);
        var row = receipts.byRequest(employee, input.receiptRequestId()).orElseThrow(StaffReceipts::missing);
        if (code.equals(row.code())) {
            applyStock(purchase.id(), row, targets, quantities, employee, traceId);
        }
        return row;
    }

    private void applyStock(long purchaseId, Row receipt, List<PurchaseRepository.ReceiptTarget> targets,
                            Map<Long, Integer> quantities, long employee, String traceId) {
        for (var target : targets) {
            int quantity = quantities.get(target.itemId());
            if (!purchases.receiveItem(target.itemId(), quantity)) {
                throw conflict("입고 수량이 발주의 남은 입고 가능량을 초과합니다.");
            }
            long inventory = stock.ensureStock(target.variantId(), receipt.locationId());
            if (!stock.addOnHand(inventory, quantity)) {
                throw conflict("입고 후 보유재고가 지원하는 최대 수량을 초과합니다.");
            }
            receipts.addLine(receipt.id(), target.itemId(), quantity);
            history.record(inventory, "PURCHASE_RECEIPT", receipt.code(), quantity, 0, employee);
        }
        purchases.changeStatus(purchaseId, purchases.hasRemaining(purchaseId) ? "PARTIALLY_RECEIVED" : "RECEIVED");
        audit.recordSuccess("EMPLOYEE", Long.toString(employee), CONFIRM, "RECEIPT", receipt.code(), traceId);
    }

    public Page<ReceivableOrder> receivable(String employeeId, String orderCode, Search page) {
        locations.require(employeeId, null, StaffInventory.READ_PERMISSION, RECEIVE_PERMISSION);
        var rows = purchases.receivable(CatalogInput.code(orderCode, "purchaseOrderId"), page);
        var visible = rows.stream().limit(page.size()).toList();
        var lines = purchases.items(visible.stream().map(PurchaseRepository.Draft::id).toList()).stream()
                .collect(Collectors.groupingBy(PurchaseRepository.Line::purchaseId, Collectors.mapping(line -> {
                    var item = line.item();
                    return new ReceivableOrder.Item(item.purchaseItemId(), item.skuId(), item.orderedQuantity(),
                            item.receivedQuantity(), item.cancelledQuantity(), item.remainingQuantity());
                }, Collectors.toList())));
        var result = visible.stream().map(row -> new ReceivableOrder(row.code(), row.status(),
                lines.getOrDefault(row.id(), List.of()))).toList();
        return new Page<>(result, page.page(), page.size(), rows.size() > page.size());
    }

    public Page<Receipt> list(String employeeId, String locationCode, String orderCode, Search page) {
        var place = locations.require(employeeId, CatalogInput.code(locationCode, "locationId"),
                StaffInventory.READ_PERMISSION);
        var rows = receipts.list(place.locationId(), CatalogInput.code(orderCode, "purchaseOrderId"), page);
        var visible = rows.stream().limit(page.size()).toList();
        var items = receipts.lines(visible.stream().map(Row::id).toList()).stream()
                .collect(Collectors.groupingBy(Line::receiptId, Collectors.mapping(Line::item, Collectors.toList())));
        return new Page<>(visible.stream().map(row -> row.response(items.getOrDefault(row.id(), List.of()))).toList(),
                page.page(), page.size(), rows.size() > page.size());
    }

    public Receipt detail(String employeeId, String code) {
        var place = locations.require(employeeId, null, StaffInventory.READ_PERMISSION);
        return receipts.detail(place.locationId(), CatalogInput.code(code, "receiptId"))
                .map(this::details).orElseThrow(StaffReceipts::missing);
    }

    private Receipt details(Row row) {
        return row.response(receipts.lines(List.of(row.id())).stream().map(Line::item).toList());
    }

    private static ApiProblem conflict(String message) {
        return new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", message);
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "입고 결과를 찾을 수 없습니다.");
    }
}
