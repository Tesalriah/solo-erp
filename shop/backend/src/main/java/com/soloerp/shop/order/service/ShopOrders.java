package com.soloerp.shop.order.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.soloerp.shop.cart.repository.ShopCartRepository;
import com.soloerp.shop.cart.repository.ShopCartRepository.State;
import com.soloerp.shop.integration.ShopErpCatalog;
import com.soloerp.shop.integration.ShopErpInventory;
import com.soloerp.shop.integration.ShopErpReservations;
import com.soloerp.shop.integration.ShopErpReservations.Item;
import com.soloerp.shop.order.dto.ShopOrder;
import com.soloerp.shop.order.repository.ShopOrderRepository;
import com.soloerp.shop.order.repository.ShopOrderRepository.Order;
import com.soloerp.shop.order.repository.ShopOrderRepository.OrderLine;
import com.soloerp.shop.web.ShopApiProblem;
import com.soloerp.shop.web.ShopApiProblem.Failure;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ShopOrders {
    private static final BigDecimal MAX_MONEY = new BigDecimal("999999999999999");
    private final ShopCartRepository carts;
    private final ShopOrderRepository orders;
    private final ShopShipmentRefresh shipments;
    private final ShopErpCatalog catalog;
    private final ShopErpInventory inventory;
    private final ShopErpReservations reservations;
    private final TransactionTemplate transactions;

    ShopOrders(ShopCartRepository carts, ShopOrderRepository orders, ShopShipmentRefresh shipments,
               ShopErpCatalog catalog, ShopErpInventory inventory, ShopErpReservations reservations,
               TransactionTemplate transactions) {
        this.carts = carts;
        this.orders = orders;
        this.shipments = shipments;
        this.catalog = catalog;
        this.inventory = inventory;
        this.reservations = reservations;
        this.transactions = transactions;
    }

    public ShopOrder create(long member, String requestKey, String clientOrderId) {
        var initial = transactions.execute(status -> {
            carts.lock(member);
            return resolve(member, requestKey, clientOrderId);
        });
        Order staged = Objects.requireNonNull(initial).orElseGet(() -> stage(member, requestKey, clientOrderId));
        if (staged.reserved()) {
            return creationResult(staged);
        }
        if (staged.reservationError() != null) {
            throw ShopApiProblem.valueOf(staged.reservationError()).exception();
        }

        String owner = UUID.randomUUID().toString();
        if (!orders.claim(staged.id(), owner)) {
            return outcome(member, staged.id());
        }
        try {
            var items = orders.lines(List.of(staged.id())).stream()
                    .map(row -> new Item(row.line().skuId(), row.line().quantity()))
                    .sorted(Comparator.comparing(Item::skuId)).toList();
            var reservation = reservations.reserve(staged.transaction(), staged.warehouse(), items);
            orders.complete(staged.id(), owner, reservation);
            return outcome(member, staged.id());
        } catch (Failure error) {
            orders.fail(staged.id(), owner, terminal(error.problem()) ? error.problem() : null);
            throw error;
        }
    }

    private Order stage(long member, String key, String clientOrderId) {
        var shopping = carts.read(member);
        var items = price(shopping);
        String warehouse = inventory.warehouse();
        return Objects.requireNonNull(transactions.execute(status -> {
            carts.lock(member);
            return resolve(member, key, clientOrderId).orElseGet(() -> {
                if (!shopping.equals(carts.read(member))) {
                    throw ShopApiProblem.ORDER_CART_CHANGED.exception();
                }
                var order = orders.create(member, clientOrderId, warehouse, items);
                orders.bind(member, key, order.id());
                return order;
            });
        }));
    }

    private Optional<Order> resolve(long member, String key, String clientOrderId) {
        var keyed = orders.byKey(member, key);
        if (keyed.isPresent()) {
            if (!keyed.get().clientOrderId().equals(clientOrderId)) {
                throw ShopApiProblem.ORDER_IDEMPOTENCY_CONFLICT.exception();
            }
            return keyed;
        }
        var byClient = orders.byClient(member, clientOrderId);
        byClient.ifPresent(order -> orders.bind(member, key, order.id()));
        return byClient;
    }

    private static boolean terminal(ShopApiProblem failure) {
        return switch (failure) {
            case ORDER_STOCK_NOT_FOUND, ORDER_STOCK_SHORTAGE, ORDER_STOCK_HELD, ORDER_RESERVATION_EXPIRED -> true;
            default -> false;
        };
    }

    private ShopOrder outcome(long member, long orderId) {
        var order = orders.byId(member, orderId).orElseThrow(ShopApiProblem.ORDER_NOT_FOUND::exception);
        if (order.reserved()) {
            return creationResult(order);
        }
        if (order.reservationError() != null) {
            throw ShopApiProblem.valueOf(order.reservationError()).exception();
        }
        throw ShopApiProblem.ORDER_IN_PROGRESS.exception();
    }

    // 예약 전에 활성 SKU와 기준가를 읽는다. 판매 스냅샷은 처리 중 장바구니가 변경돼도 그대로 유지한다.
    private List<ShopOrder.Line> price(State cart) {
        if (cart.items().isEmpty() || cart.items().size() > 100) {
            throw ShopApiProblem.INVALID_ORDER_INPUT.exception();
        }
        var result = new ArrayList<ShopOrder.Line>();
        var total = BigDecimal.ZERO;
        for (var item : cart.items()) {
            String sku = item.sku().toUpperCase(Locale.ROOT);
            var offer = catalog.findSku(sku).orElseThrow(ShopApiProblem.ORDER_STOCK_NOT_FOUND::exception);
            var amount = new BigDecimal(offer.unitPrice()).multiply(BigDecimal.valueOf(item.quantity()));
            total = total.add(amount);
            if (total.compareTo(MAX_MONEY) > 0) {
                throw ShopApiProblem.INVALID_ORDER_INPUT.exception();
            }
            result.add(new ShopOrder.Line("LINE-" + (result.size() + 1), sku, offer.productName(), item.quantity(),
                    offer.unitPrice(), "0", amount.toPlainString()));
        }
        return List.copyOf(result);
    }

    public ShopOrder get(long member, String orderId) {
        try {
            long id = Long.parseLong(orderId);
            var order = orders.requireVisible(member, id);
            if ("CONFIRMED".equals(order.status())) {
                shipments.refreshVisible(order);
                order = orders.requireVisible(member, id);
            }
            return view(order);
        } catch (NumberFormatException invalid) {
            throw ShopApiProblem.ORDER_NOT_FOUND.exception();
        }
    }

    public ShopOrder.Page list(long member, String clientOrderId, String state, int page, int size) {
        if (clientOrderId != null) {
            // 주문 ID로 좁힌 요청은 상태 필터를 적용하기 전에 해당 주문의 출고를 갱신한다.
            orders.list(member, clientOrderId, null, 0, 1).forEach(shipments::refreshVisible);
        }
        var fetched = orders.list(member, clientOrderId, state, page, size);
        boolean more = fetched.size() > size;
        var visible = more ? fetched.subList(0, size) : fetched;
        var lines = orders.lines(visible.stream().map(Order::id).toList()).stream()
                .collect(Collectors.groupingBy(OrderLine::order, Collectors.mapping(OrderLine::line, Collectors.toList())));
        return new ShopOrder.Page(visible.stream().map(order -> order.view(lines.getOrDefault(order.id(), List.of())))
                .toList(), page, size, more);
    }

    // 기존 주문이 출고되는 등 상태가 바뀌어도 생성 요청은 당시 완료 결과를 반환한다.
    private ShopOrder creationResult(Order order) {
        ShopOrder stored = view(order);
        return new ShopOrder(stored.orderId(), stored.clientOrderId(), "PENDING_PAYMENT", "SUCCEEDED",
                stored.reservationExpiresAt(), null, stored.items());
    }

    private ShopOrder view(Order order) {
        return order.view(orders.lines(List.of(order.id())).stream().map(OrderLine::line).toList());
    }
}