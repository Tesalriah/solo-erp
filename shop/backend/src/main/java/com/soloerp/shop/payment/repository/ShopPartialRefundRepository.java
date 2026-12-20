package com.soloerp.shop.payment.repository;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ShopPartialRefundRepository {
    private final JdbcClient jdbc;

    ShopPartialRefundRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 원주문 행을 잠근 상태에서 이전에 처리한 품목별 수량과 금액을 함께 대조한다.
    public List<Target> targets(long order, long id) {
        return jdbc.sql("""
                SELECT i.id,o.external_item_id,o.quantity,o.paid_amount,
                       i.normal_quantity+i.defective_quantity,
                       COALESCE(previous.quantity,0),COALESCE(previous.amount,0)
                FROM order_return_item i JOIN order_item o ON o.id=i.order_item_id
                LEFT JOIN (
                    SELECT p.order_item_id,SUM(p.normal_quantity+p.defective_quantity) AS quantity,
                           SUM(GREATEST(COALESCE(p.erp_refunded_amount,0),COALESCE(local.amount,0))) AS amount
                    FROM order_return_item p JOIN order_return r ON r.id=p.order_return_id
                    LEFT JOIN (
                        SELECT f.order_return_item_id,SUM(f.amount) AS amount FROM refund_item f
                        JOIN refund h ON h.id=f.refund_id AND h.status IN ('PENDING','SUCCEEDED')
                        GROUP BY f.order_return_item_id
                    ) local ON local.order_return_item_id=p.id
                    WHERE r.order_id=:order AND r.id<>:id AND (p.erp_refunded_amount IS NOT NULL OR local.amount IS NOT NULL)
                    GROUP BY p.order_item_id
                ) previous ON previous.order_item_id=o.id
                WHERE i.order_return_id=:id AND o.order_id=:order
                    AND i.normal_quantity+i.defective_quantity>0 AND i.erp_refunded_amount IS NULL
                ORDER BY o.external_item_id
                """).param("order", order).param("id", id).query((r, i) -> new Target(r.getLong(1),
                r.getString(2), r.getInt(3), r.getBigDecimal(4), r.getInt(5), r.getLong(6), r.getBigDecimal(7))).list();
    }

    public boolean hasFullRefund(long payment) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM refund
                    WHERE full_refund_payment_id=:payment AND status IN ('PENDING','SUCCEEDED'))
                """).param("payment", payment).query(Boolean.class).single();
    }

    public long capture(long payment, long orderReturn, String reference, BigDecimal total, Instant completed) {
        // 모의 환불 원장은 Shop DB다. 품목과 ERP 전송 이벤트도 같은 트랜잭션에서 기록한다.
        jdbc.sql("""
                INSERT INTO refund(payment_id,order_return_id,refund_reference,purpose,amount,status,created_at,completed_at)
                VALUES(:payment,:orderReturn,:reference,'PARTIAL_RETURN',:total,'SUCCEEDED',:time,:time)
                """).param("payment", payment).param("orderReturn", orderReturn).param("reference", reference)
                .param("total", total).param("time", LocalDateTime.ofInstant(completed, ZoneOffset.UTC), Types.TIMESTAMP).update();
        return jdbc.sql("SELECT id FROM refund WHERE refund_reference=:reference").param("reference", reference).query(Long.class).single();
    }

    public void addLine(long refund, long item, BigDecimal amount) {
        jdbc.sql("INSERT INTO refund_item(refund_id,order_return_item_id,amount) VALUES(:refund,:item,:amount)")
                .param("refund", refund).param("item", item).param("amount", amount).update();
    }

    public void complete(long orderReturn, String reference, String erpReference) {
        int count = jdbc.sql("""
                UPDATE refund SET erp_refund_reference=:erpReference
                WHERE order_return_id=:id AND refund_reference=:reference AND status='SUCCEEDED'
                """).param("id", orderReturn).param("reference", reference).param("erpReference", erpReference).update();
        if (count != 1) {
            throw new IllegalStateException("저장한 Shop 부분 환불을 찾을 수 없습니다.");
        }
    }

    public record Target(long id, String item, int quantity, BigDecimal paid, int accepted, long previousQuantity,
                         BigDecimal previousAmount) {
    }
}
