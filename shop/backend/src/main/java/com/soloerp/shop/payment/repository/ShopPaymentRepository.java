package com.soloerp.shop.payment.repository;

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

import com.soloerp.shop.payment.dto.ShopPayment;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ShopPaymentRepository {
    private static final String PROJECTION = """
            SELECT p.id,p.order_id,p.payment_reference,p.status,p.amount,p.completed_at,
                   COALESCE(p.client_payment_id,p.payment_reference) AS client_payment_id
            FROM payment p
            """;
    private final JdbcClient jdbc;

    ShopPaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 고객 단위 키를 기존 결제에 연결하고 원 주문의 소유권도 대조한다.
    public Optional<Payment> byKey(long member, String key) {
        return jdbc.sql(PROJECTION + """
                JOIN shop_payment_request_key k ON k.payment_id=p.id
                JOIN orders o ON o.id=p.order_id AND o.member_id=k.member_id
                WHERE k.member_id=:member AND k.request_key=:key
                """).param("member", member).param("key", bytes(key)).query(ShopPaymentRepository::map).optional();
    }

    public Optional<Payment> byClient(long order, String client) {
        return jdbc.sql(PROJECTION + " WHERE p.order_id=:order AND p.client_payment_id=:client")
                .param("order", order).param("client", client).query(ShopPaymentRepository::map).optional();
    }

    public Payment get(long order, long payment) {
        return jdbc.sql(PROJECTION + " WHERE p.order_id=:order AND p.id=:id").param("order", order)
                .param("id", payment).query(ShopPaymentRepository::map)
                .optional().orElseThrow(ShopApiProblem.PAYMENT_NOT_FOUND::exception);
    }

    public boolean hasPaymentInEffect(long order) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM payment WHERE order_id=:order AND status IN ('PENDING','SUCCEEDED'))")
                .param("order", order).query(Boolean.class).single();
    }

    public List<Payment> inEffect(long order) {
        return jdbc.sql(PROJECTION + " WHERE p.order_id=:order AND p.status IN ('PENDING','SUCCEEDED') LIMIT 2")
                .param("order", order).query(ShopPaymentRepository::map).list();
    }

    public Payment capture(long order, String client, BigDecimal amount, Instant now) {
        String reference = "SHOP-PAY-" + UUID.randomUUID().toString().toUpperCase(Locale.ROOT);
        jdbc.sql("""
                INSERT INTO payment (order_id,client_payment_id,payment_reference,amount,status,created_at,completed_at)
                VALUES (:order,:client,:reference,:amount,'SUCCEEDED',:now,:now)
                """).param("order", order).param("client", client).param("reference", reference)
                .param("amount", amount).param("now", LocalDateTime.ofInstant(now, ZoneOffset.UTC)).update();
        return byClient(order, client).orElseThrow();
    }

    public void bind(long member, String key, long payment) {
        jdbc.sql("""
                INSERT INTO shop_payment_request_key (member_id,request_key,payment_id)
                VALUES (:member,:key,:payment)
                """).param("member", member).param("key", bytes(key)).param("payment", payment).update();
    }

    public List<ShopPayment> list(long order, String client, int page, int size) {
        return jdbc.sql(PROJECTION + """
                WHERE p.order_id=:order AND (:client IS NULL OR p.client_payment_id=:client
                    OR (p.client_payment_id IS NULL AND p.payment_reference=:client))
                ORDER BY p.id DESC LIMIT :limit OFFSET :offset
                """).param("order", order).param("client", client).param("limit", size + 1)
                .param("offset", (long) page * size).query(ShopPaymentRepository::map).list().stream().map(Payment::view).toList();
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static Payment map(ResultSet row, int index) throws SQLException {
        var completed = row.getObject("completed_at", LocalDateTime.class);
        long id = row.getLong("id");
        return new Payment(id, row.getLong("order_id"), row.getString("payment_reference"),
                new ShopPayment(Long.toString(id), row.getString("client_payment_id"), row.getString("status"),
                        row.getBigDecimal("amount").toPlainString(), completed == null ? null : completed.toInstant(ZoneOffset.UTC)));
    }

    public record Payment(long id, long order, String reference, ShopPayment view) {
    }
}