package com.soloerp.shop.returns.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.soloerp.shop.integration.ShopErpInventory;
import com.soloerp.shop.integration.ShopErpReturns;
import com.soloerp.shop.integration.ShopErpReturns.Result;
import com.soloerp.shop.integration.ShopErpReturns.Submission;
import com.soloerp.shop.order.repository.ShopOrderRepository;
import com.soloerp.shop.order.service.ShopOrders;
import com.soloerp.shop.payment.service.ShopPartialRefunds;
import com.soloerp.shop.returns.dto.ShopReturn;
import com.soloerp.shop.returns.dto.ShopReturn.Request;
import com.soloerp.shop.returns.repository.ShopReturnRepository;
import com.soloerp.shop.returns.repository.ShopReturnRepository.Row;
import com.soloerp.shop.returns.repository.ShopReturnRepository.StoredLine;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ShopReturns {
    private final ShopReturnRepository returns;
    private final ShopOrderRepository orders;
    private final ShopOrders orderReads;
    private final ShopErpInventory inventory;
    private final ShopErpReturns erp;
    private final ShopPartialRefunds partialRefunds;
    private final TransactionTemplate tx;

    ShopReturns(ShopReturnRepository returns, ShopOrderRepository orders, ShopOrders orderReads,
                ShopErpInventory inventory, ShopErpReturns erp, ShopPartialRefunds partialRefunds, TransactionTemplate tx) {
        this.returns = returns;
        this.orders = orders;
        this.orderReads = orderReads;
        this.inventory = inventory;
        this.erp = erp;
        this.partialRefunds = partialRefunds;
        this.tx = tx;
    }

    public ShopReturn create(long member, String orderId, String key, Request request) {
        long order = parse(orderId, ShopApiProblem.ORDER_NOT_FOUND);
        var received = Instant.now().truncatedTo(ChronoUnit.MICROS);
        orderReads.get(member, orderId);

        Started started;
        try {
            started = Objects.requireNonNull(tx.execute(status -> register(member, order, key, request, received)));
        } catch (DuplicateKeyException collision) {
            throw ShopApiProblem.RETURN_IDEMPOTENCY_CONFLICT.exception();
        }
        Row row = started.row();
        if (row.failure() != null) {
            throw ShopApiProblem.valueOf(row.failure()).exception();
        }
        if (row.erpReference() != null) {
            return view(row);
        }
        var payload = new Submission(row.reference(), row.transaction(), row.received(), request.items());
        try {
            var result = started.created() ? erp.submit(payload)
                    : erp.find(row.reference()).orElseGet(() -> erp.submit(payload));
            return synchronize(member, row, result);
        } catch (ShopApiProblem.Failure error) {
            switch (error.problem()) {
                case RETURN_WINDOW_EXPIRED, RETURN_QUANTITY_EXCEEDED, RETURN_STATE_CONFLICT, RETURN_IDEMPOTENCY_CONFLICT ->
                    tx.executeWithoutResult(status -> returns.reject(row.id(), error.problem().name()));
                default -> { /* 재전송 전에 같은 ERP 반품이 접수됐는지 확인한다. */ }
            }
            throw error;
        }
    }

    private Started register(long member, long id, String key, Request request, Instant received) {
        var order = orders.lockForPayment(member, id);
        var keyed = returns.byKey(member, key);
        var previous = keyed.or(() -> returns.byClient(member, id, request.clientReturnId()));
        if (previous.isPresent()) {
            var row = previous.get();
            if (row.order() != id || !row.client().equals(request.clientReturnId())
                    || !requested(view(row)).equals(request.items())) {
                throw ShopApiProblem.RETURN_IDEMPOTENCY_CONFLICT.exception();
            }
            if (keyed.isEmpty()) {
                returns.bind(member, key, row.id());
            }
            return new Started(row, false);
        }
        if (!"SHIPPED".equals(order.status()) || order.shippedAt() == null || received.isBefore(order.shippedAt())) {
            throw ShopApiProblem.RETURN_STATE_CONFLICT.exception();
        }
        if (received.isAfter(order.shippedAt().plus(7, ChronoUnit.DAYS))) {
            throw ShopApiProblem.RETURN_WINDOW_EXPIRED.exception();
        }
        var originals = returns.originals(id).stream()
                .collect(Collectors.toMap(item -> item.externalItemId().toUpperCase(Locale.ROOT), Function.identity()));
        for (var item : request.items()) {
            var original = originals.get(item.externalItemId());
            if (original == null || item.quantity() > original.quantity()) {
                throw ShopApiProblem.RETURN_QUANTITY_EXCEEDED.exception();
            }
        }
        String reference = "SHOP-RET-" + UUID.randomUUID().toString().toUpperCase(Locale.ROOT);
        String warehouse = order.warehouse() == null ? inventory.warehouse() : order.warehouse();
        returns.add(id, reference, request.clientReturnId(), warehouse, received);
        var row = returns.byClient(member, id, request.clientReturnId()).orElseThrow();
        for (var item : request.items()) {
            returns.addLine(row.id(), originals.get(item.externalItemId()).id(), item.quantity());
        }
        returns.bind(member, key, row.id());
        return new Started(row, true);
    }

    public ShopReturn.Page list(long member, String orderId, String client, int page, int size) {
        long order = parse(orderId, ShopApiProblem.ORDER_NOT_FOUND);
        orders.requireVisible(member, order);
        var rows = returns.list(member, order, client, page, size);
        boolean more = rows.size() > size;
        var visible = more ? rows.subList(0, size) : rows;
        if (visible.isEmpty()) {
            return new ShopReturn.Page(List.of(), page, size, more);
        }
        if (client != null) {
            return new ShopReturn.Page(visible.stream().map(row -> refresh(member, row)).toList(), page, size, more);
        }
        var lines = returns.lines(visible.stream().map(Row::id).toList()).stream()
                .collect(Collectors.groupingBy(StoredLine::id, Collectors.mapping(StoredLine::line, Collectors.toList())));
        return new ShopReturn.Page(visible.stream().map(row -> row.view(lines.getOrDefault(row.id(), List.of()))).toList(),
                page, size, more);
    }

    public ShopReturn detail(long member, String orderId, String reference) {
        long order = parse(orderId, ShopApiProblem.ORDER_NOT_FOUND);
        long id = parse(reference, ShopApiProblem.RETURN_NOT_FOUND);
        return refresh(member, find(member, order, id, false));
    }

    private ShopReturn refresh(long member, Row row) {
        if (row.failure() != null) {
            return view(row);
        }
        if (row.erpReference() == null) {
            return erp.find(row.reference()).map(result -> synchronize(member, row, result)).orElseGet(() -> view(row));
        }
        return synchronize(member, row, erp.detail(row.erpReference()));
    }

    // 고객이 주문을 다시 열지 않아도 ERP에서 검수한 건을 발견한다.
    public void refreshDueRefunds() {
        long start = System.nanoTime();
        for (var row : returns.dueForRefundCheck()) {
            if (System.nanoTime() - start >= Duration.ofSeconds(2).toNanos()) {
                return;
            }
            if (returns.claimRefundCheck(row.id())) {
                try {
                    refresh(row.member(), row);
                } catch (ShopApiProblem.Failure unavailable) {
                    return;
                }
            }
        }
    }

    private ShopReturn synchronize(long member, Row row, Result remote) {
        String warehouse = row.warehouse() == null ? inventory.warehouse() : row.warehouse();
        if (!row.reference().equals(remote.externalReturnId()) || !row.transaction().equals(remote.externalTransactionId())
                || !warehouse.equalsIgnoreCase(remote.locationId()) || !row.received().equals(remote.requestedAt())
                || (row.erpReference() != null && !row.erpReference().equals(remote.returnId()))
                || remote.items().stream().anyMatch(ShopReturns::invalidLine)
                || !requested(view(row)).equals(ShopReturn.sorted(remote.items().stream().map(ShopReturn.Line::requested).toList()))) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        var refundedItems = erp.refundedItems(remote);
        var amount = refundedItems.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        var priceByItem = returns.originals(row.order()).stream().collect(Collectors.toMap(
                item -> item.externalItemId().toUpperCase(Locale.ROOT), item -> item.paid()));
        var cap = remote.items().stream().filter(line -> (long) line.normalQuantity() + line.defectiveQuantity() > 0)
                .map(line -> priceByItem.getOrDefault(line.requested().externalItemId(), BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.compareTo(cap) > 0) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        return Objects.requireNonNull(tx.execute(status -> {
            orders.lockPaymentState(row.order());
            var latest = find(member, row.order(), row.id(), true);
            if (latest.erpReference() != null && !latest.erpReference().equals(remote.returnId())) {
                throw ShopApiProblem.ERP_UNAVAILABLE.exception();
            }
            // 접수·검수·환불 응답이 늦게 도착해도 이미 저장한 상태와 금액을 되돌리지 않는다.
            if (latest.failure() == null && canApply(latest, remote, amount)) {
                returns.synchronize(row.id(), remote, amount, refundedItems);
                latest = find(member, row.order(), row.id(), false);
                partialRefunds.stage(latest);
                latest = find(member, row.order(), row.id(), false);
            }
            return view(latest);
        }));
    }

    private static boolean invalidLine(ShopReturn.Line line) {
        return line == null || line.externalItemId() == null || line.requestedQuantity() < 1
                || line.normalQuantity() < 0 || line.defectiveQuantity() < 0
                || (long) line.normalQuantity() + line.defectiveQuantity() > line.requestedQuantity();
    }

    private static boolean canApply(Row row, Result result, BigDecimal amount) {
        int previous = stage(row.status());
        int next = stage(result.status());
        return row.erpReference() == null || (amount.compareTo(row.refunded()) >= 0
                && (next > previous || (next == previous && row.status().equals(result.status()))));
    }

    private static int stage(String status) {
        return switch (status) {
            case "REFUNDED", "REJECTED" -> 3;
            case "REFUND_PENDING" -> 2;
            case "INSPECTED" -> 1;
            default -> 0;
        };
    }

    private Row find(long member, long order, long id, boolean lock) {
        return returns.detail(member, order, id, lock).orElseThrow(ShopApiProblem.RETURN_NOT_FOUND::exception);
    }

    private ShopReturn view(Row row) {
        return row.view(returns.lines(List.of(row.id())).stream().map(StoredLine::line).toList());
    }

    private static List<ShopReturn.Item> requested(ShopReturn result) {
        return ShopReturn.sorted(result.items().stream().map(ShopReturn.Line::requested).toList());
    }

    private static long parse(String value, ShopApiProblem error) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            throw error.exception();
        }
    }

    private record Started(Row row, boolean created) {
    }
}
