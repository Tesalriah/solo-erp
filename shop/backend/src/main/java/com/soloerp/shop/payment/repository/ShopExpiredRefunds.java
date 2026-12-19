package com.soloerp.shop.payment.repository;

import java.math.BigDecimal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ShopExpiredRefunds {
    private final JdbcClient jdbc;

    ShopExpiredRefunds(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // Shop DB가 로컬 모의 환불의 원장이다. 먼저 기존 결과를 확인하고 같은 결제의 전액 환불을 한 건만 저장한다.
    public Outcome confirm(long payment, BigDecimal amount, boolean recover) {
        String reference = ShopPaymentOutbox.refundKey(payment);
        var previous = jdbc.sql("""
                SELECT refund_reference,payment_id,purpose,amount,status FROM refund
                WHERE full_refund_payment_id=:payment FOR UPDATE
                """).param("payment", payment).query((row, index) -> new Refund(row.getString(1), row.getLong(2),
                row.getString(3), row.getBigDecimal(4), row.getString(5))).optional();
        if (previous.isPresent()) {
            var row = previous.get();
            if (!reference.equals(row.reference()) || row.payment() != payment || !"RESERVATION_EXPIRED".equals(row.purpose())
                    || amount.compareTo(row.amount()) != 0) {
                return Outcome.MISMATCH;
            }
            if ("SUCCEEDED".equals(row.status())) {
                return Outcome.SUCCEEDED;
            }
            if ("FAILED".equals(row.status()) && recover) {
                jdbc.sql("""
                        UPDATE refund SET status='SUCCEEDED',completed_at=UTC_TIMESTAMP(6) WHERE refund_reference=:reference
                        """).param("reference", reference).update();
                return Outcome.SUCCEEDED;
            }
            return Outcome.RETRY;
        }
        jdbc.sql("""
                INSERT INTO refund(payment_id,refund_reference,full_refund_payment_id,purpose,amount,status,created_at,completed_at)
                VALUES (:payment,:reference,:payment,'RESERVATION_EXPIRED',:amount,'SUCCEEDED',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """).param("payment", payment).param("reference", reference).param("amount", amount).update();
        return Outcome.SUCCEEDED;
    }

    public enum Outcome { SUCCEEDED, RETRY, MISMATCH }

    private record Refund(String reference, long payment, String purpose, BigDecimal amount, String status) {
    }
}