package com.soloerp.erp.returns.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.audit.repository.AuditLog;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.idempotency.repository.OperationMemos;
import com.soloerp.erp.integrationauth.security.ChannelAccess;
import com.soloerp.erp.inventory.service.InventoryWrites;
import com.soloerp.erp.returns.dto.IntegratedRefund;
import com.soloerp.erp.returns.dto.RefundConfirmation;
import com.soloerp.erp.returns.repository.RefundRepository;
import com.soloerp.erp.returns.repository.ReturnRepository;
import com.soloerp.erp.returns.repository.ReturnRepository.Row;
import com.soloerp.erp.web.ApiProblem;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class ChannelRefunds {
    private static final String CONFIRM = "REFUND_CONFIRM";
    private final ReturnRepository returns;
    private final RefundRepository refunds;
    private final InventoryWrites writes;
    private final OperationMemos memos;
    private final ObjectMapper json;
    private final AuditLog audit;

    ChannelRefunds(ReturnRepository returns, RefundRepository refunds, InventoryWrites writes,
                   OperationMemos memos, ObjectMapper json, AuditLog audit) {
        this.returns = returns;
        this.refunds = refunds;
        this.writes = writes;
        this.memos = memos;
        this.json = json;
        this.audit = audit;
    }

    public IntegratedRefund confirm(Jwt client, String returnId, String headerKey, RefundConfirmation input, String traceId) {
        var source = ChannelAccess.requireSalesChannel(client);
        var key = InventoryWrites.key(headerKey);
        long id = ChannelReturns.identifier(returnId);
        return writes.transact(() -> confirm(client, source, id, key, input, traceId));
    }

    private IntegratedRefund confirm(Jwt client, String source, long id, String key, RefundConfirmation input, String traceId) {
        var requested = visible(client, source, id);
        // 같은 원판매의 다른 반품까지 직렬화하여 완료 환불액을 같은 기준으로 누적한다.
        var sale = returns.lockSale(source, requested.externalTransactionId()).orElseThrow(ChannelRefunds::missing);
        var current = returns.staffReturn(sale.locationId(), id, true).orElseThrow(ChannelRefunds::missing);
        String hash = writes.hash(new Request(id, input));
        var memo = memos.lockMemo(source, CONFIRM, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), IntegratedRefund.class);
        }
        var repeated = refunds.byExternal(source, input.externalRefundId());
        if (repeated.isPresent()) {
            var existing = repeated.get();
            var result = refunds.details(List.of(existing)).getFirst();
            var lines = result.items().stream().map(item -> new RefundConfirmation.Line(
                    item.externalItemId().toUpperCase(Locale.ROOT), item.amount())).toList();
            var original = new RefundConfirmation(result.externalRefundId(), result.completedAt(), RefundConfirmation.sorted(lines));
            InventoryWrites.verifyHash(hash, writes.hash(new Request(existing.returnId(), original)));
            return remember(source, key, result);
        }
        checkState(current, input);
        var items = refunds.targets(id).stream()
                .collect(Collectors.toMap(RefundRepository.Target::externalItemId, Function.identity()));
        for (var line : input.items()) {
            var item = items.get(line.externalItemId());
            if (item == null || item.refunded()) {
                throw conflict("아직 환불을 완료하지 않은 검수 인정 품목만 처리할 수 있습니다.");
            }
            if (item.spent().add(new BigDecimal(line.amount())).compareTo(item.paid()) > 0) {
                throw new ApiProblem(HttpStatus.CONFLICT, "REFUND_LIMIT_EXCEEDED", "원판매 품목의 실결제액을 초과할 수 없습니다.");
            }
        }
        var saved = refunds.add(id, source, input);
        for (var line : input.items()) {
            refunds.addLine(saved.id(), items.get(line.externalItemId()).itemId(), new BigDecimal(line.amount()));
        }
        // 검수 때 기록된 재고는 건드리지 않고 완료 환불과 반품 상태만 갱신한다.
        refunds.updateReturn(id, refunds.hasOutstanding(id) ? "REFUND_PENDING" : "REFUNDED");
        var result = refunds.details(List.of(saved)).getFirst();
        // 환불을 처음 등록한 요청만 완료 환불 참조와 추적 ID를 기록한다.
        audit.recordSuccess("SERVICE_CLIENT", client.getSubject(), CONFIRM, "REFUND", result.refundId(), traceId);
        return remember(source, key, result);
    }

    @Transactional(readOnly = true)
    public Page<IntegratedRefund> list(Jwt client, String returnId, String externalRefundId, Search page) {
        var source = ChannelAccess.requireSalesChannel(client);
        long id = ChannelReturns.identifier(returnId);
        visible(client, source, id);
        var rows = refunds.list(id, source, CatalogInput.code(externalRefundId, "externalRefundId"), page);
        return new Page<>(refunds.details(rows.stream().limit(page.size()).toList()), page.page(), page.size(),
                rows.size() > page.size());
    }

    private Row visible(Jwt client, String source, long id) {
        var locations = client.getClaimAsStringList("locations");
        if (locations == null || locations.isEmpty()) {
            throw missing();
        }
        return returns.byId(source, locations, id).orElseThrow(ChannelRefunds::missing);
    }

    private static void checkState(Row row, RefundConfirmation input) {
        if (!("INSPECTED".equals(row.status()) || "REFUND_PENDING".equals(row.status()))
                || row.inspectedAt() == null || input.completedAt().isBefore(row.inspectedAt())
                || input.completedAt().isAfter(Instant.now())) {
            throw conflict("검수에서 인정된 반품만 검수 이후 완료한 환불을 기록할 수 있습니다.");
        }
    }

    private IntegratedRefund remember(String source, String key, IntegratedRefund result) {
        memos.complete(source, CONFIRM, key, 201, json.writeValueAsString(result));
        return result;
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "접근할 수 있는 반품을 찾을 수 없습니다.");
    }

    private static ApiProblem conflict(String message) {
        return new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", message);
    }

    private record Request(long returnId, RefundConfirmation refund) {
    }
}
