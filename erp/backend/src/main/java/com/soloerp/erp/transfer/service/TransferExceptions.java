package com.soloerp.erp.transfer.service;

import java.util.List;
import java.util.UUID;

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
import com.soloerp.erp.transfer.dto.TransferDecision;
import com.soloerp.erp.transfer.dto.TransferException;
import com.soloerp.erp.transfer.dto.TransferExceptionCreate;
import com.soloerp.erp.transfer.dto.TransferExceptionCreate.Type;
import com.soloerp.erp.transfer.repository.TransferExceptionRepository;
import com.soloerp.erp.transfer.repository.TransferExceptionRepository.Entry;
import com.soloerp.erp.transfer.repository.TransferExceptionRepository.Item;
import com.soloerp.erp.transfer.repository.TransferRepository;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
public class TransferExceptions {
    public static final String REQUEST_PERMISSION = "inventory:transfer-exception";
    public static final String APPROVE_PERMISSION = "inventory:transfer-exception-approve";
    private static final String REQUEST = "TRANSFER_EXCEPTION_REQUEST";
    private static final String DECIDE = "TRANSFER_EXCEPTION_DECISION";

    private final StaffLocationAccess locations;
    private final TransferRepository transfers;
    private final TransferExceptionRepository exceptions;
    private final StaffInventoryRepository stock;
    private final StockHistoryRepository history;
    private final OperationMemos memos;
    private final InventoryWrites writes;
    private final AuditLog audit;
    private final ObjectMapper json;

    TransferExceptions(StaffLocationAccess locations, TransferRepository transfers, TransferExceptionRepository exceptions,
                       StaffInventoryRepository stock, StockHistoryRepository history, OperationMemos memos,
                       InventoryWrites writes, AuditLog audit, ObjectMapper json) {
        this.locations = locations;
        this.transfers = transfers;
        this.exceptions = exceptions;
        this.stock = stock;
        this.history = history;
        this.memos = memos;
        this.writes = writes;
        this.audit = audit;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public Page<TransferException> list(String employee, String code, Search page) {
        var assigned = locations.requireAny(employee, null, StaffInventory.READ_PERMISSION,
                StockTransfers.APPROVE_PERMISSION, APPROVE_PERMISSION);
        var transfer = transfers.detail(assigned.locationId(), CatalogInput.code(code, "transferId"))
                .orElseThrow(TransferExceptions::missing);
        var rows = exceptions.list(transfer.id(), page);
        return new Page<>(rows.stream().limit(page.size()).toList(), page.page(), page.size(), rows.size() > page.size());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TransferException request(String employeeId, String code, String token, TransferExceptionCreate input, String traceId) {
        var site = locations.require(employeeId, null, StaffInventory.READ_PERMISSION, REQUEST_PERMISSION);
        var transfer = transfers.lockDestination(site.locationId(), CatalogInput.code(code, "transferId"))
                .orElseThrow(TransferExceptions::missing);
        String scope = "ERP_STAFF_" + employeeId;
        String key = InventoryWrites.key(token);
        String hash = writes.hash(List.of(transfer.code(), input));
        var memo = memos.lockMemo(scope, REQUEST, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), TransferException.class);
        }

        var prior = exceptions.byRequest(transfer.id(), input.exceptionRequestId());
        Entry result;
        if (prior.isPresent()) {
            result = prior.get();
            InventoryWrites.verifyHash(hash, result.requestHash());
        } else {
            var line = eligible(transfer.id(), input.skuId(), input.type(), input.quantity());
            String exception = "TEX-" + UUID.randomUUID();
            exceptions.add(exception, transfer.id(), line.id(), Long.parseLong(employeeId), input, hash);
            audit.recordSuccess("EMPLOYEE", employeeId, REQUEST, "TRANSFER_EXCEPTION", exception, traceId, input.reason());
            result = exceptions.byCode(transfer.id(), exception).orElseThrow(TransferExceptions::missing);
        }
        memos.complete(scope, REQUEST, key, 201, json.writeValueAsString(result.response()));
        return result.response();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TransferException decide(String employeeId, String code, String exceptionCode, String token,
                                     TransferDecision decision, String traceId) {
        var site = locations.require(employeeId, null, APPROVE_PERMISSION);
        var transfer = transfers.lockDestination(site.locationId(), CatalogInput.code(code, "transferId"))
                .orElseThrow(TransferExceptions::missing);
        var entry = exceptions.byCode(transfer.id(), CatalogInput.code(exceptionCode, "exceptionId"))
                .orElseThrow(TransferExceptions::missing);
        long employee = Long.parseLong(employeeId);
        if (entry.requester() == employee) {
            throw new AccessDeniedException("본인이 요청한 예외 조정을 승인하거나 반려할 수 없습니다.");
        }
        String scope = "ERP_STAFF_" + employeeId;
        String key = InventoryWrites.key(token);
        String hash = writes.hash(List.of(employeeId, entry.response().exceptionId(), decision));
        var memo = memos.lockMemo(scope, DECIDE, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), TransferException.class);
        }

        if (entry.decisionHash() != null) {
            InventoryWrites.verifyHash(hash, entry.decisionHash());
        } else {
            boolean approved = "APPROVE".equals(decision.action());
            if (!"PENDING_APPROVAL".equals(entry.response().status())) {
                throw conflict("승인 대기 중인 예외만 처리할 수 있습니다.");
            }
            if (approved) {
                approve(entry, transfer.id(), site.locationId(), transfer.destinationCode(), employee, decision.reason());
            }
            exceptions.decide(entry.id(), employee, approved ? "APPROVED" : "REJECTED", hash);
            if (approved) {
                transfers.refreshArrivalStatus(transfer.id());
            }
            audit.recordSuccess("EMPLOYEE", employeeId, "TRANSFER_EXCEPTION_" + decision.action(), "TRANSFER_EXCEPTION",
                    entry.response().exceptionId(), traceId, decision.reason());
        }
        var result = exceptions.byCode(transfer.id(), entry.response().exceptionId()).orElseThrow(TransferExceptions::missing);
        memos.complete(scope, DECIDE, key, 200, json.writeValueAsString(result.response()));
        return result.response();
    }

    private void approve(Entry entry, long transfer, long location, String destination, long employee, String reason) {
        var pending = entry.response();
        var type = Type.valueOf(pending.type());
        // 신청 후 다른 입고나 조정이 있었을 수 있으므로 승인 직전 잔량을 다시 확인한다.
        var line = eligible(transfer, pending.skuId(), type, pending.quantity());
        if (type == Type.TRANSIT_LOSS) {
            exceptions.approveLoss(line.id(), pending.quantity());
        } else {
            if (transfers.activeLocation(destination).isEmpty()) {
                throw conflict("활성 도착 장소에서만 초과 수량을 조정할 수 있습니다.");
            }
            long inventory = stock.ensureStock(line.variant(), location);
            if (!stock.addOnHand(inventory, pending.quantity())) {
                throw conflict("조정 후 정상재고가 지원하는 최대 수량을 초과합니다.");
            }
            history.record(inventory, "TRANSFER_EXCESS_ADJUSTMENT", pending.exceptionId(), pending.quantity(), 0, employee);
        }
        exceptions.recordAdjustment(entry, line.id(), employee, reason);
    }

    private Item eligible(long transfer, String sku, Type type, int quantity) {
        var item = exceptions.item(transfer, sku).orElseThrow(() -> conflict("출고된 이동 품목만 조정할 수 있습니다."));
        long capacity = type == Type.TRANSIT_LOSS ? item.transit() : item.excess();
        if (quantity > capacity) {
            throw conflict("현재 이동 잔량 또는 미조정 초과량보다 큰 수량을 조정할 수 없습니다.");
        }
        return item;
    }

    private static ApiProblem conflict(String message) {
        return new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", message);
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "담당 장소에서 이동 예외를 찾을 수 없습니다.");
    }
}
