package com.soloerp.erp.purchase.service;

import java.util.List;
import java.util.Locale;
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
import com.soloerp.erp.purchase.dto.PurchaseCreate;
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
    private static final String CREATE = "PURCHASE_CREATE";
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
        if (!purchases.activeSupplier(supplier)) {
            throw conflict("활성 거래처를 선택해 주세요.");
        }

        var skuCodes = input.items().stream().map(PurchaseCreate.Item::skuId).distinct().toList();
        var variants = purchases.activeVariants(skuCodes).stream().collect(Collectors.toMap(
                variant -> variant.sku().toUpperCase(Locale.ROOT), Variant::id));
        if (variants.size() != skuCodes.size()) {
            throw conflict("발주할 수 있는 활성 SKU를 확인해 주세요.");
        }

        String code = "PO-" + UUID.randomUUID();
        purchases.tryCreate(code, input.purchaseRequestId(), hash, supplier, employee);
        var row = purchases.byRequest(employee, input.purchaseRequestId()).orElseThrow(PurchaseOrders::missing);
        if (code.equals(row.code())) {
            input.items().forEach(item -> purchases.addLine(row.id(), variants.get(item.skuId()), item));
            audit.recordSuccess("EMPLOYEE", Long.toString(employee), CREATE, "PURCHASE_ORDER", code, traceId);
        }
        return row;
    }

    public Page<PurchaseOrder> list(String employeeId, String supplierId, String status, Search page) {
        requirePurchaser(employeeId);
        if (status != null && !STATUSES.contains(status)) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "발주 상태 값을 확인해 주세요.");
        }

        Long supplier = supplierId == null ? null : CatalogInput.id(supplierId, "supplierId");
        var rows = purchases.list(supplier, status, page);
        var visible = rows.stream().limit(page.size()).toList();
        var items = purchases.items(visible.stream().map(Draft::id).toList()).stream()
                .collect(Collectors.groupingBy(Line::purchaseId, Collectors.mapping(Line::item, Collectors.toList())));
        var data = visible.stream().map(row -> row.response(items.getOrDefault(row.id(), List.of()))).toList();
        return new Page<>(data, page.page(), page.size(), rows.size() > page.size());
    }

    public PurchaseOrder detail(String employeeId, String code) {
        requirePurchaser(employeeId);
        return purchases.byCode(CatalogInput.code(code, "purchaseOrderId"))
                .map(this::details).orElseThrow(PurchaseOrders::missing);
    }

    private PurchaseOrder details(Draft row) {
        return row.response(purchases.items(List.of(row.id())).stream().map(Line::item).toList());
    }

    // 로그인 세션의 권한이 남아 있어도 실제 재직·계정·역할을 다시 확인한다.
    private long requirePurchaser(String employeeId) {
        long employee = Long.parseLong(employeeId);
        if (!catalog.hasActivePermission(employee, MANAGE_PERMISSION)) {
            throw new AccessDeniedException("구매 담당 권한이 필요합니다.");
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
