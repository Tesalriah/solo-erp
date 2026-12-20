package com.soloerp.shop.order.repository;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.soloerp.shop.integration.ShopErpReservations.Reservation;
import com.soloerp.shop.order.dto.ShopOrder;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ShopOrderRepository {
    private static final String PROJECTION = """
            SELECT o.id, COALESCE(o.client_order_id, o.external_transaction_id) AS client_order_id,
                   o.external_transaction_id, o.warehouse_code, o.status, o.integration_status,
                   o.erp_reservation_id, o.reservation_expires_at, o.reservation_error, o.shipped_at
            FROM orders o
            """;
    private final JdbcClient jdbc;

    ShopOrderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Order> byKey(long member, String key) {
        return jdbc.sql(PROJECTION + """
                JOIN shop_order_creation_key k ON k.order_id = o.id
                WHERE k.member_id = :member AND k.request_key = :key AND o.member_id = :member
                """).param("member", member).param("key", key.getBytes(StandardCharsets.UTF_8))
                .query(ShopOrderRepository::order).optional();
    }

    public Optional<Order> byClient(long member, String clientOrderId) {
        return jdbc.sql(PROJECTION + " WHERE o.member_id = :member AND o.client_order_id = :client")
                .param("member", member).param("client", clientOrderId).query(ShopOrderRepository::order).optional();
    }

    public Optional<Order> byId(long member, long id) {
        return jdbc.sql(PROJECTION + " WHERE o.member_id = :member AND o.id = :id")
                .param("member", member).param("id", id).query(ShopOrderRepository::order).optional();
    }

    public Order requireVisible(long member, long id) {
        return byId(member, id).filter(Order::reserved).orElseThrow(ShopApiProblem.ORDER_NOT_FOUND::exception);
    }

    // 결제와 취소가 같은 주문에 동시에 진행되지 않도록 회원 조건을 적용한 주문 행을 잠근다.
    public Order lockForPayment(long member, long id) {
        return jdbc.sql(PROJECTION +
                " WHERE o.member_id=:member AND o.id=:id AND o.erp_reservation_id IS NOT NULL FOR UPDATE")
                .param("member", member).param("id", id).query(ShopOrderRepository::order)
                .optional().orElseThrow(ShopApiProblem.ORDER_NOT_FOUND::exception);
    }

    public String lockPaymentState(long id) {
        return jdbc.sql("SELECT status FROM orders WHERE id=:id FOR UPDATE").param("id", id).query(String.class).single();
    }

    public void recordCapturedPayment(long id, Instant paidAt) {
        expectTransition(jdbc.sql("UPDATE orders SET paid_at=:time,integration_status='PENDING' WHERE id=:id AND status='PENDING_PAYMENT'")
                .param("time", utc(paidAt)).param("id", id).update());
    }

    public void confirmPayment(long id, Instant shippedAt) {
        expectTransition(jdbc.sql("""
                UPDATE orders SET integration_status=IF(status='CANCEL_PENDING' AND :shipped IS NULL,'PENDING','SUCCEEDED'),
                    status=IF(status='CANCEL_PENDING' AND :shipped IS NULL,status,:state),shipped_at=:shipped
                WHERE id=:id AND status IN ('PENDING_PAYMENT','CANCEL_PENDING')
                """).param("state", shippedAt == null ? "CONFIRMED" : "SHIPPED")
                .param("shipped", shippedAt == null ? null : utc(shippedAt)).param("id", id).update());
    }

    public void beginCancellation(long id) {
        expectTransition(jdbc.sql("""
                UPDATE orders SET status='CANCEL_PENDING',integration_status='PENDING'
                WHERE id=:id AND status IN ('PENDING_PAYMENT','CONFIRMED','CANCEL_PENDING')
                """).param("id", id).update());
    }

    public void finishCancellation(long id) {
        expectTransition(jdbc.sql("""
                UPDATE orders SET status='CANCELLED',integration_status='SUCCEEDED',cancelled_at=UTC_TIMESTAMP(6)
                WHERE id=:id AND status='CANCEL_PENDING'
                """).param("id", id).update());
    }

    public void setPaymentIntegration(long id, String state) {
        jdbc.sql("UPDATE orders SET integration_status=:state WHERE id=:id AND status IN ('PENDING_PAYMENT','CANCEL_PENDING')")
                .param("state", state).param("id", id).update();
    }

    private static void expectTransition(int updated) {
        if (updated != 1) {
            throw ShopApiProblem.PAYMENT_STATE_CONFLICT.exception();
        }
    }

    // 회원의 장바구니 행을 잠근 트랜잭션에서 주문 키와 품목 스냅샷을 함께 기록한다.
    public Order create(long member, String clientOrderId, String warehouse, List<ShopOrder.Line> lines) {
        String transaction = "SHOP-" + UUID.randomUUID().toString().toUpperCase(Locale.ROOT);
        jdbc.sql("""
                INSERT INTO orders (member_id, client_order_id, external_transaction_id, warehouse_code,
                                    status, integration_status, created_at)
                VALUES (:member, :client, :transaction, :warehouse, 'PENDING_PAYMENT', 'PENDING', UTC_TIMESTAMP(6))
                """).param("member", member).param("client", clientOrderId).param("transaction", transaction)
                .param("warehouse", warehouse).update();
        var order = byClient(member, clientOrderId).orElseThrow();
        for (var item : lines) {
            jdbc.sql("""
                    INSERT INTO order_item (order_id, external_item_id, sku_code, product_name,
                                            quantity, unit_price, discount_amount, paid_amount)
                    VALUES (:order, :item, :sku, :name, :quantity, :price, :discount, :paid)
                    """).param("order", order.id()).param("item", item.externalItemId()).param("sku", item.skuId())
                    .param("name", item.productName()).param("quantity", item.quantity())
                    .param("price", new BigDecimal(item.unitPrice())).param("discount", new BigDecimal(item.discountAmount()))
                    .param("paid", new BigDecimal(item.paidAmount())).update();
        }
        return order;
    }

    public void bind(long member, String key, long order) {
        jdbc.sql("""
                INSERT INTO shop_order_creation_key (member_id, request_key, order_id)
                VALUES (:member, :key, :order)
                """).param("member", member).param("key", key.getBytes(StandardCharsets.UTF_8)).param("order", order).update();
    }

    // ERP 호출에는 연결을 점유하지 않는 만료형 처리권을 사용한다. 종료된 오래된 작업은 스스로 상태를 갱신할 수 없다.
    public boolean claim(long order, String owner) {
        return jdbc.sql("""
                UPDATE orders SET reservation_owner = :owner, reservation_lease_until = UTC_TIMESTAMP(6) + INTERVAL 30 SECOND
                WHERE id = :order AND erp_reservation_id IS NULL AND reservation_error IS NULL
                    AND (reservation_lease_until IS NULL OR reservation_lease_until <= UTC_TIMESTAMP(6))
                """).param("owner", owner).param("order", order).update() == 1;
    }

    public boolean complete(long order, String owner, Reservation reservation) {
        return jdbc.sql("""
                UPDATE orders SET erp_reservation_id = :reservation, reservation_expires_at = :expiry,
                    integration_status = 'SUCCEEDED', reservation_owner = NULL, reservation_lease_until = NULL
                WHERE id = :order AND reservation_owner = :owner AND erp_reservation_id IS NULL
                """).param("reservation", reservation.reservationId()).param("expiry", utc(reservation.expiresAt()))
                .param("order", order).param("owner", owner).update() == 1;
    }

    public void fail(long order, String owner, ShopApiProblem terminal) {
        jdbc.sql("""
                UPDATE orders SET reservation_error = :failure, integration_status = :state,
                    reservation_owner = NULL, reservation_lease_until = NULL
                WHERE id = :order AND reservation_owner = :owner AND erp_reservation_id IS NULL
                """).param("failure", terminal == null ? null : terminal.name())
                .param("state", terminal == null ? "RETRY_PENDING" : "REQUIRES_REVIEW")
                .param("order", order).param("owner", owner).update();
    }

    public List<Order> dueForShipmentCheck(int limit) {
        return jdbc.sql(PROJECTION + """
                WHERE o.status='CONFIRMED' AND o.shipped_at IS NULL
                    AND o.erp_reservation_id IS NOT NULL AND o.warehouse_code IS NOT NULL
                    AND (o.shipment_next_check_at IS NULL OR o.shipment_next_check_at <= UTC_TIMESTAMP(6))
                ORDER BY o.shipment_next_check_at, o.id LIMIT :limit
                """).param("limit", limit).query(ShopOrderRepository::order).list();
    }

    // 상세 조회와 스케줄러가 같은 주문의 ERP 조회를 반복하지 않도록 다음 시각을 원자적으로 선점한다.
    public boolean claimShipmentCheck(long id) {
        return jdbc.sql("""
                UPDATE orders SET shipment_next_check_at=UTC_TIMESTAMP(6) + INTERVAL 30 SECOND
                WHERE id=:id AND status='CONFIRMED' AND shipped_at IS NULL
                    AND erp_reservation_id IS NOT NULL AND warehouse_code IS NOT NULL
                    AND (shipment_next_check_at IS NULL OR shipment_next_check_at <= UTC_TIMESTAMP(6))
                """).param("id", id).update() == 1;
    }

    public void recordShipmentCheckStatus(long id, String checkStatus) {
        jdbc.sql("""
                UPDATE orders SET integration_status=:checkStatus
                WHERE id=:id AND status='CONFIRMED' AND shipped_at IS NULL
                """).param("id", id).param("checkStatus", checkStatus).update();
    }

    public void recordShipment(long id, Instant shipped) {
        jdbc.sql("""
                UPDATE orders SET status='SHIPPED',shipped_at=:shipped,integration_status='SUCCEEDED'
                WHERE id=:id AND status='CONFIRMED' AND shipped_at IS NULL
                """).param("id", id).param("shipped", utc(shipped)).update();
    }

    public List<Order> list(long member, String client, String state, int page, int size) {
        // 예약 결과가 확인된 주문만 고객 목록에 노출한다. 기존 데이터는 당시 채널 거래 ID로 찾을 수 있다.
        return jdbc.sql(PROJECTION + """
                WHERE o.member_id = :member AND o.erp_reservation_id IS NOT NULL
                    AND (:state IS NULL OR o.status = :state)
                    AND (:client IS NULL OR o.client_order_id = :client OR
                         (o.client_order_id IS NULL AND o.external_transaction_id = :client))
                ORDER BY o.created_at DESC, o.id DESC LIMIT :limit OFFSET :offset
                """).param("member", member).param("client", client).param("state", state).param("limit", size + 1)
                .param("offset", (long) page * size).query(ShopOrderRepository::order).list();
    }

    public List<OrderLine> lines(List<Long> orders) {
        if (orders.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT order_id, external_item_id, sku_code, product_name, quantity, unit_price, discount_amount, paid_amount
                FROM order_item WHERE order_id IN (:orders) ORDER BY order_id, id
                """).param("orders", orders).query((row, index) -> new OrderLine(row.getLong("order_id"),
                new ShopOrder.Line(row.getString("external_item_id"), row.getString("sku_code"),
                        row.getString("product_name"), row.getInt("quantity"), row.getBigDecimal("unit_price").toPlainString(),
                        row.getBigDecimal("discount_amount").toPlainString(), row.getBigDecimal("paid_amount").toPlainString())))
                .list();
    }

    private static Order order(ResultSet row, int index) throws SQLException {
        return new Order(row.getLong("id"), row.getString("client_order_id"), row.getString("external_transaction_id"),
                row.getString("warehouse_code"), row.getString("status"), row.getString("integration_status"),
                row.getString("erp_reservation_id"), instant(row.getObject("reservation_expires_at", LocalDateTime.class)),
                row.getString("reservation_error"), instant(row.getObject("shipped_at", LocalDateTime.class)));
    }

    // DB의 DATETIME에는 시간대가 없으므로 실행 JVM의 기본 시간대와 무관하게 UTC로 해석한다.
    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    public record Order(long id, String clientOrderId, String transaction, String warehouse, String status,
                        String integrationStatus, String reservation, Instant expiresAt, String reservationError, Instant shippedAt) {
        public boolean reserved() {
            return reservation != null;
        }

        public ShopOrder view(List<ShopOrder.Line> lines) {
            return new ShopOrder(Long.toString(id), clientOrderId, status, integrationStatus, expiresAt, shippedAt, lines);
        }
    }

    public record OrderLine(long order, ShopOrder.Line line) {
    }
}