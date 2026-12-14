package com.soloerp.erp.purchase.service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.soloerp.erp.audit.repository.AuditLog;
import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.catalog.repository.CatalogRepository;
import com.soloerp.erp.idempotency.repository.OperationMemos;
import com.soloerp.erp.inventory.service.InventoryWrites;
import com.soloerp.erp.purchase.dto.PurchaseAction;
import com.soloerp.erp.purchase.dto.PurchaseAction.Action;
import com.soloerp.erp.purchase.dto.PurchaseCreate;
import com.soloerp.erp.purchase.dto.PurchaseEdit;
import com.soloerp.erp.purchase.dto.PurchaseOrder;
import com.soloerp.erp.purchase.repository.PurchaseRepository;
import com.soloerp.erp.purchase.repository.PurchaseRepository.Draft;
import com.soloerp.erp.purchase.repository.PurchaseRepository.Line;
import com.soloerp.erp.purchase.repository.PurchaseRepository.Variant;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
@Transactional(readOnly = true)
public class PurchaseOrders {
    public static final String MANAGE_PERMISSION = "purchase:manage";
    public static final String APPROVE_PERMISSION = "purchase:approve";
    private static final String CREATE = "PURCHASE_CREATE";
    private static final String CHANGE = "PURCHASE_ACTION";
    private static final Set<String> STATUSES = Set.of("DRAFT", "SUBMITTED", "APPROVED", "REJECTED", "CONFIRMED",
            "PARTIALLY_RECEIVED", "RECEIVED", "REMAINDER_CANCELLED", "CANCELLED");

    private final PurchaseRepository purchases;
    private final CatalogRepository catalog;
    private final OperationMemos memos;
    private final InventoryWrites hashes;
    private final AuditLog audit;
    private final ObjectMapper json;

    PurchaseOrders(PurchaseRepository purchases, CatalogRepository catalog, OperationMemos memos,
                   InventoryWrites hashes, AuditLog audit, ObjectMapper json) {
        this.purchases = purchases;
        this.catalog = catalog;
        this.memos = memos;
        this.hashes = hashes;
        this.audit = audit;
        this.json = json;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PurchaseOrder create(String employeeId, String headerKey, PurchaseCreate input, String traceId) {
        long employee = requirePurchaser(employeeId);
        String key = InventoryWrites.key(headerKey);
        String source = "ERP_STAFF_" + employeeId;
        String hash = hashes.hash(input);
        var memo = memos.lockMemo(source, CREATE, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), PurchaseOrder.class);
        }

        var previous = purchases.byRequest(employee, input.purchaseRequestId());
        var row = previous.orElseGet(() -> createDraft(employee, input, hash, traceId));
        InventoryWrites.verifyHash(hash, row.hash());
        var response = details(row);
        memos.complete(source, CREATE, key, 201, json.writeValueAsString(response));
        return response;
    }

    private Draft createDraft(long employee, PurchaseCreate input, String hash, String traceId) {
        long supplier = Long.parseLong(input.supplierId());
        requireSupplier(supplier);

        var variants = requireVariants(input.items().stream().map(PurchaseCreate.Item::skuId).distinct().toList());

        String code = "PO-" + UUID.randomUUID();
        purchases.tryCreate(code, input.purchaseRequestId(), hash, supplier, employee);
        var row = purchases.byRequest(employee, input.purchaseRequestId()).orElseThrow(PurchaseOrders::missing);
        if (code.equals(row.code())) {
            input.items().forEach(item -> purchases.addLine(row.id(), variants.get(item.skuId()), item));
            audit.recordSuccess("EMPLOYEE", Long.toString(employee), CREATE, "PURCHASE_ORDER", code, traceId);
        }
        return row;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PurchaseOrder edit(String employeeId, String code, PurchaseEdit input, String traceId) {
        requirePurchaser(employeeId);
        var row = lock(code);
        requireStatus(row, "DRAFT");

        boolean changed = false;
        if (input.supplierId() != null) {
            long supplier = Long.parseLong(input.supplierId());
            requireSupplier(supplier);
            if (supplier != row.supplierId()) {
                purchases.changeSupplier(row.id(), supplier);
                changed = true;
            }
        }
        if (input.items() != null) {
            var previous = purchases.items(List.of(row.id())).stream().map(Line::item)
                    .map(item -> new PurchaseCreate.Item(item.skuId().toUpperCase(Locale.ROOT),
                            item.orderedQuantity(), item.unitCost())).sorted(PurchaseCreate.Item.ORDER).toList();
            if (!previous.equals(input.items())) {
                var variants = requireVariants(input.items().stream().map(PurchaseCreate.Item::skuId).distinct().toList());
                purchases.clearDraftLines(row.id());
                input.items().forEach(item -> purchases.addLine(row.id(), variants.get(item.skuId()), item));
                changed = true;
            }
        }
        if (changed) {
            audit.recordSuccess("EMPLOYEE", employeeId, "PURCHASE_EDIT", "PURCHASE_ORDER", row.code(), traceId);
        }
        return details(purchases.byCode(row.code()).orElseThrow(PurchaseOrders::missing));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PurchaseOrder act(String employeeId, String code, String headerKey, PurchaseAction input, String traceId) {
        boolean decision = input.action() == Action.APPROVE || input.action() == Action.REJECT;
        long employee = requirePermission(employeeId, decision ? APPROVE_PERMISSION : MANAGE_PERMISSION);
        String orderCode = CatalogInput.code(code, "purchaseOrderId").toUpperCase(Locale.ROOT);
        String source = "ERP_STAFF_" + employeeId;
        String key = InventoryWrites.key(headerKey);
        String hash = hashes.hash(List.of(orderCode, input));
        var memo = memos.lockMemo(source, CHANGE, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), PurchaseOrder.class);
        }

        var row = lock(orderCode);
        switch (input.action()) {
            case SUBMIT -> submit(row, employee);
            case APPROVE, REJECT -> decide(row, employee, input);
            case CONFIRM -> {
                requireStatus(row, "APPROVED");
                purchases.changeStatus(row.id(), "CONFIRMED");
            }
            case CANCEL_REMAINDER -> cancelRemaining(row);
        }
        audit.recordSuccess("EMPLOYEE", employeeId, "PURCHASE_" + input.action().name(), "PURCHASE_ORDER",
                row.code(), traceId, input.reason());
        var response = details(purchases.byCode(row.code()).orElseThrow(PurchaseOrders::missing));
        memos.complete(source, CHANGE, key, 200, json.writeValueAsString(response));
        return response;
    }

    private void submit(Draft row, long employee) {
        requireStatus(row, "DRAFT");
        if (employee != row.requestedBy()) {
            throw new AccessDeniedException("초안을 작성한 직원이 승인을 요청해야 합니다.");
        }
        requireSupplier(row.supplierId());
        var codes = purchases.items(List.of(row.id())).stream().map(Line::item).map(PurchaseOrder.Item::skuId)
                .map(code -> code.toUpperCase(Locale.ROOT)).distinct().toList();
        if (codes.isEmpty()) {
            throw conflict("승인을 요청할 발주 품목이 없습니다.");
        }
        requireVariants(codes);
        purchases.changeStatus(row.id(), "SUBMITTED");
    }

    private void decide(Draft row, long employee, PurchaseAction input) {
        requireStatus(row, "SUBMITTED");
        if (employee == row.requestedBy()) {
            throw new AccessDeniedException("본인이 요청한 발주는 승인하거나 반려할 수 없습니다.");
        }
        purchases.decide(row.id(), input.action() == Action.APPROVE, employee, input.reason());
    }

    private void cancelRemaining(Draft row) {
        if (!"CONFIRMED".equals(row.status()) && !"PARTIALLY_RECEIVED".equals(row.status())) {
            throw conflict("확정 후 미입고 잔량이 있는 발주만 취소할 수 있습니다.");
        }
        var wasReceived = purchases.items(List.of(row.id())).stream().anyMatch(line -> line.item().receivedQuantity() > 0);
        if (purchases.cancelRemaining(row.id()) == 0) {
            throw conflict("취소할 미입고 잔량이 없습니다.");
        }
        purchases.changeStatus(row.id(), wasReceived ? "REMAINDER_CANCELLED" : "CANCELLED");
    }

    private Draft lock(String code) {
        return purchases.lockByCode(CatalogInput.code(code, "purchaseOrderId")).orElseThrow(PurchaseOrders::missing);
    }

    private static void requireStatus(Draft row, String expected) {
        if (!expected.equals(row.status())) {
            throw conflict("현재 발주 상태에서는 이 작업을 진행할 수 없습니다.");
        }
    }

    private void requireSupplier(long supplierId) {
        if (!purchases.activeSupplier(supplierId)) {
            throw conflict("활성 거래처를 선택해 주세요.");
        }
    }

    private Map<String, Long> requireVariants(List<String> skuCodes) {
        var variants = purchases.activeVariants(skuCodes).stream().collect(Collectors.toMap(
                variant -> variant.sku().toUpperCase(Locale.ROOT), Variant::id));
        if (variants.size() != skuCodes.size()) {
            throw conflict("발주할 수 있는 활성 SKU를 확인해 주세요.");
        }
        return variants;
    }

    public Page<PurchaseOrder> list(String employeeId, String supplierId, String status, Search page) {
        boolean purchaser = canRead(employeeId);
        if (status != null && !STATUSES.contains(status)) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "발주 상태 값을 확인해 주세요.");
        }

        Long supplier = supplierId == null ? null : CatalogInput.id(supplierId, "supplierId");
        if (!purchaser && status != null && !"SUBMITTED".equals(status)) {
            return new Page<>(List.of(), page.page(), page.size(), false);
        }
        var rows = purchases.list(supplier, purchaser ? status : "SUBMITTED", page);
        var visible = rows.stream().limit(page.size()).toList();
        var items = purchases.items(visible.stream().map(Draft::id).toList()).stream()
                .collect(Collectors.groupingBy(Line::purchaseId, Collectors.mapping(Line::item, Collectors.toList())));
        var data = visible.stream().map(row -> row.response(items.getOrDefault(row.id(), List.of()))).toList();
        return new Page<>(data, page.page(), page.size(), rows.size() > page.size());
    }

    public PurchaseOrder detail(String employeeId, String code) {
        boolean purchaser = canRead(employeeId);
        return purchases.byCode(CatalogInput.code(code, "purchaseOrderId"))
                .filter(row -> purchaser || "SUBMITTED".equals(row.status()))
                .map(this::details).orElseThrow(PurchaseOrders::missing);
    }

    private PurchaseOrder details(Draft row) {
        return row.response(purchases.items(List.of(row.id())).stream().map(Line::item).toList());
    }

    // 승인 전용 직원에게는 판단이 필요한 승인 대기 발주만 노출한다.
    private boolean canRead(String employeeId) {
        long employee = Long.parseLong(employeeId);
        if (catalog.hasActivePermission(employee, MANAGE_PERMISSION)) {
            return true;
        }
        requirePermission(employeeId, APPROVE_PERMISSION);
        return false;
    }

    // 로그인 세션의 권한이 남아 있어도 실제 재직·계정·역할을 다시 확인한다.
    private long requirePurchaser(String employeeId) {
        return requirePermission(employeeId, MANAGE_PERMISSION);
    }

    private long requirePermission(String employeeId, String permission) {
        long employee = Long.parseLong(employeeId);
        if (!catalog.hasActivePermission(employee, permission)) {
            throw new AccessDeniedException("해당 발주 작업의 권한이 필요합니다.");
        }
        return employee;
    }

    private static ApiProblem conflict(String message) {
        return new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", message);
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "발주서를 찾을 수 없습니다.");
    }
}
