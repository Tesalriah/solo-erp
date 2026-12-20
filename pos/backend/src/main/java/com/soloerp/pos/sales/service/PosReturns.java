package com.soloerp.pos.sales.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.soloerp.pos.auth.repository.PosAccountRepository.StoreScope;
import com.soloerp.pos.integration.ErpReturnClient;
import com.soloerp.pos.integration.ErpReturnClient.Register;
import com.soloerp.pos.integration.ErpReturnClient.Result;
import com.soloerp.pos.sales.dto.PosReturn;
import com.soloerp.pos.sales.dto.PosReturn.Request;
import com.soloerp.pos.sales.dto.PosSaleSearch;
import com.soloerp.pos.sales.repository.PosReturnRepository;
import com.soloerp.pos.sales.repository.PosReturnRepository.Row;
import com.soloerp.pos.sales.repository.PosSaleRepository;
import com.soloerp.pos.web.PosApiProblem;
import com.soloerp.pos.web.PosApiProblem.PosApiException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PosReturns {
    private final PosReturnRepository returns;
    private final PosSaleRepository repository;
    private final PosSales sales;
    private final ErpReturnClient erp;
    private final PosPartialRefunds partialRefunds;
    private final TransactionTemplate tx;

    PosReturns(PosReturnRepository returns, PosSaleRepository repository, PosSales sales, ErpReturnClient erp,
               PosPartialRefunds partialRefunds, TransactionTemplate tx) {
        this.returns = returns;
        this.repository = repository;
        this.sales = sales;
        this.erp = erp;
        this.partialRefunds = partialRefunds;
        this.tx = tx;
    }

    public PosReturn create(StoreScope store, long saleId, String key, Request request) {
        Started started;
        try {
            started = Objects.requireNonNull(tx.execute(status -> register(store, saleId, key, request)));
        } catch (DuplicateKeyException duplicate) {
            throw PosApiProblem.SALE_CONFLICT.exception();
        }
        var row = started.row();
        if (row.submissionFailure() != null) {
            throw PosApiProblem.valueOf(row.submissionFailure()).exception();
        }
        if (row.erpReference() != null) {
            return view(row);
        }
        var payload = new Register(row.reference(), row.transaction(), row.requestedAt(), request.items());
        try {
            // ERP 응답 유실 뒤에는 같은 업무 ID를 조회하고, 없을 때만 같은 최초 시각과 키로 다시 보낸다.
            var remote = started.created() ? erp.submit(row.id(), payload)
                    : erp.find(row.reference()).orElseGet(() -> erp.submit(row.id(), payload));
            return synchronize(row, remote);
        } catch (PosApiException failure) {
            var problem = failure.problem();
            if (problem == PosApiProblem.RETURN_WINDOW_EXPIRED || problem == PosApiProblem.RETURN_QUANTITY_EXCEEDED
                    || problem == PosApiProblem.SALE_STATE_CONFLICT) {
                tx.executeWithoutResult(status -> returns.reject(row.id(), problem.name()));
            }
            throw failure;
        }
    }

    private Started register(StoreScope store, long saleId, String key, Request request) {
        var sale = repository.lockForWrite(store.storeId(), saleId);
        var byKey = returns.byKey(store.storeId(), key);
        var previous = byKey.or(() -> returns.byReference(request.clientReturnId()));
        if (previous.isPresent()) {
            var row = previous.get();
            if (row.saleId() != saleId || row.storeId() != store.storeId()
                    || !row.reference().equals(request.clientReturnId()) || !items(view(row)).equals(request.items())) {
                throw PosApiProblem.SALE_CONFLICT.exception();
            }
            requireLocation(store, row.erpLocation());
            if (byKey.isEmpty()) {
                returns.register(store.storeId(), key, row.id());
            }
            return new Started(row, false);
        }
        var summary = sales.detail(store.storeId(), Long.toString(saleId));
        if (!"COMPLETED".equals(sale.status()) || summary.completedAt() == null) {
            throw PosApiProblem.SALE_STATE_CONFLICT.exception();
        }
        requireLocation(store, sale.reservationLocation());
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (now.isAfter(summary.completedAt().plus(7, ChronoUnit.DAYS))) {
            throw PosApiProblem.RETURN_WINDOW_EXPIRED.exception();
        }
        var catalog = returns.originalItems(saleId).stream().collect(Collectors.toMap(
                line -> line.reference().toUpperCase(Locale.ROOT), Function.identity()));
        if (request.items().stream().anyMatch(item -> !catalog.containsKey(item.externalItemId())
                || item.quantity() > catalog.get(item.externalItemId()).quantity())) {
            throw PosApiProblem.RETURN_QUANTITY_EXCEEDED.exception();
        }
        long id = returns.add(saleId, request.clientReturnId(), store.erpLocationCode(), now);
        for (var line : request.items()) {
            returns.addLine(id, catalog.get(line.externalItemId()).id(), line.quantity());
        }
        returns.register(store.storeId(), key, id);
        return new Started(find(store.storeId(), saleId, id, false), true);
    }

    public PosReturn.Page list(StoreScope store, long saleId, String reference, String page, String size) {
        sales.detail(store.storeId(), Long.toString(saleId));
        var pagination = PosSaleSearch.from(null, null, null, null, null, page, size);
        var rows = returns.list(store.storeId(), saleId, PosReturn.reference(reference), pagination.page(), pagination.size());
        var visible = rows.stream().limit(pagination.size()).toList();
        var result = reference == null ? returns.views(visible) : visible.stream().map(row -> refresh(store, row)).toList();
        return new PosReturn.Page(result, pagination.page(), pagination.size(), rows.size() > pagination.size());
    }

    public PosReturn detail(StoreScope store, long saleId, long returnId) {
        return refresh(store, find(store.storeId(), saleId, returnId, false));
    }

    private PosReturn refresh(StoreScope store, Row row) {
        requireLocation(store, row.erpLocation());
        return refresh(row);
    }

    private PosReturn refresh(Row row) {
        if (row.submissionFailure() != null) {
            return view(row);
        }
        if (row.erpReference() == null) {
            return erp.find(row.reference()).map(result -> synchronize(row, result)).orElseGet(() -> view(row));
        }
        return synchronize(row, erp.detail(row.erpReference()));
    }

    // 매장 직원의 상세 조회가 없어도 ERP가 확정한 검수 결과를 확인한다.
    public void refreshDueRefunds() {
        long start = System.nanoTime();
        for (var row : returns.dueForRefundCheck()) {
            if (System.nanoTime() - start >= Duration.ofSeconds(2).toNanos()) {
                return;
            }
            if (returns.claimRefundCheck(row.id())) {
                try {
                    refresh(row);
                } catch (PosApiException unavailable) {
                    return;
                }
            }
        }
    }

    private PosReturn synchronize(Row row, Result remote) {
        var expected = items(view(row));
        var actual = remote.items().stream().map(line -> new PosReturn.Item(
                line.externalItemId().toUpperCase(Locale.ROOT), line.requestedQuantity()))
                .sorted(Comparator.comparing(PosReturn.Item::externalItemId)).toList();
        if (!row.reference().equals(remote.externalReturnId()) || !row.transaction().equals(remote.externalTransactionId())
                || (row.erpLocation() == null || !row.erpLocation().equalsIgnoreCase(remote.locationId())) || !row.requestedAt().equals(remote.requestedAt())
                || (row.erpReference() != null && !row.erpReference().equals(remote.returnId())) || !expected.equals(actual)) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
        for (var line : remote.items()) {
            if (line.normalQuantity() < 0 || line.defectiveQuantity() < 0
                    || (long) line.normalQuantity() + line.defectiveQuantity() > line.requestedQuantity()) {
                throw PosApiProblem.ERP_UNAVAILABLE.exception();
            }
        }
        var refundedItems = erp.refundedItems(remote);
        var amount = refundedItems.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.signum() < 0 || amount.scale() != 0 || amount.precision() > 15) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
        return Objects.requireNonNull(tx.execute(status -> {
            repository.lockForWrite(row.storeId(), row.saleId());
            var latest = find(row.storeId(), row.saleId(), row.id(), true);
            // 늦게 도착한 조회 결과가 이미 반영된 검수나 환불을 되돌리지 않게 한다.
            if (latest.erpReference() != null && !latest.erpReference().equals(remote.returnId())) {
                throw PosApiProblem.ERP_UNAVAILABLE.exception();
            }
            int oldStage = stage(latest.status());
            int newStage = stage(remote.status());
            if (latest.erpReference() == null || (amount.compareTo(latest.returned()) >= 0
                    && (newStage > oldStage || (newStage == oldStage && remote.status().equals(latest.status()))))) {
                returns.synchronize(row.id(), remote, amount, refundedItems);
                latest = find(row.storeId(), row.saleId(), row.id(), false);
                partialRefunds.stage(latest);
                latest = find(row.storeId(), row.saleId(), row.id(), false);
            }
            return view(latest);
        }));
    }

    private Row find(long store, long saleId, long id, boolean lock) {
        return returns.detail(store, saleId, id, lock).orElseThrow(PosApiProblem.RETURN_NOT_FOUND::exception);
    }

    private PosReturn view(Row row) {
        return returns.views(List.of(row)).getFirst();
    }

    private static void requireLocation(StoreScope store, String expected) {
        if (expected != null && !store.erpLocationCode().equalsIgnoreCase(expected)) {
            throw PosApiProblem.FORBIDDEN.exception();
        }
    }

    private static List<PosReturn.Item> items(PosReturn saleReturn) {
        return saleReturn.items().stream().map(line -> new PosReturn.Item(line.externalItemId().toUpperCase(Locale.ROOT),
                line.requestedQuantity())).sorted(Comparator.comparing(PosReturn.Item::externalItemId)).toList();
    }

    private static int stage(String state) {
        return switch (state) {
            case "REFUNDED", "REJECTED" -> 3;
            case "REFUND_PENDING" -> 2;
            case "INSPECTED" -> 1;
            default -> 0;
        };
    }

    private record Started(Row row, boolean created) {
    }
}
