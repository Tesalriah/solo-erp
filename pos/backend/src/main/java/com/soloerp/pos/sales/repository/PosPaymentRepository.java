package com.soloerp.pos.sales.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.soloerp.pos.sales.dto.PosPayment;
import com.soloerp.pos.web.PosApiProblem;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class PosPaymentRepository {
    private static final String FIELDS = "SELECT p.id, p.sales_id, p.payment_reference, p.status, p.amount, p.completed_at ";
    private final JdbcClient jdbc;

    PosPaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 같은 판매의 결제 및 취소 전이는 이 판매 행을 잠근 뒤 확인한다.
    public Sale lockSale(long storeId, long saleId) {
        return jdbc.sql("""
                SELECT s.external_transaction_id, s.erp_reservation_id, s.status,
                    (SELECT k.erp_location_code FROM sale_creation_key k WHERE k.sale_id = s.id LIMIT 1) AS reserved_location
                FROM sales s WHERE s.id = :saleId AND s.store_id = :storeId
                AND (s.erp_reservation_id IS NOT NULL
                    OR NOT EXISTS (SELECT 1 FROM sale_creation_key k WHERE k.sale_id = s.id))
                FOR UPDATE
                """).param("saleId", saleId).param("storeId", storeId)
                .query((row, index) -> new Sale(row.getString(1), row.getString(2), row.getString(3), row.getString(4)))
                .optional().orElseThrow(PosApiProblem.SALE_NOT_FOUND::exception);
    }

    public Optional<Payment> byKey(long storeId, String key) {
        return jdbc.sql(FIELDS + """
                FROM payment_request_key k JOIN payment p ON p.id = k.payment_id
                WHERE k.store_id = :storeId AND k.request_key = :key
                """).param("storeId", storeId).param("key", key).query(PosPaymentRepository::payment).optional();
    }

    public Optional<Payment> byReference(String reference) {
        return jdbc.sql(FIELDS + "FROM payment p WHERE p.payment_reference = :reference")
                .param("reference", reference).query(PosPaymentRepository::payment).optional();
    }

    public List<PosPayment> list(long saleId, String reference, int page, int size) {
        return jdbc.sql(FIELDS + """
                FROM payment p WHERE p.sales_id = :saleId
                    AND (:reference IS NULL OR p.payment_reference = :reference)
                ORDER BY p.id DESC LIMIT :limit OFFSET :offset
                """).param("saleId", saleId).param("reference", reference, java.sql.Types.VARCHAR)
                .param("limit", size + 1).param("offset", (long) page * size)
                .query((row, index) -> payment(row, index).view()).list();
    }

    public PosPayment detail(long saleId, long paymentId) {
        return jdbc.sql(FIELDS + "FROM payment p WHERE p.sales_id = :saleId AND p.id = :paymentId")
                .param("saleId", saleId).param("paymentId", paymentId)
                .query((row, index) -> payment(row, index).view()).optional()
                .orElseThrow(PosApiProblem.PAYMENT_NOT_FOUND::exception);
    }

    public long insert(long saleId, String reference, BigDecimal amount, LocalDateTime now) {
        var ids = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO payment (sales_id, payment_reference, amount, status, created_at, completed_at)
                VALUES (:saleId, :reference, :amount, 'SUCCEEDED', :now, :now)
                """).param("saleId", saleId).param("reference", reference).param("amount", amount)
                .param("now", now).update(ids, "id");
        return ids.getKey().longValue();
    }

    public void register(long storeId, String key, long paymentId) {
        jdbc.sql("""
                INSERT INTO payment_request_key (store_id, request_key, payment_id)
                VALUES (:storeId, :key, :paymentId)
                """).param("storeId", storeId).param("key", key).param("paymentId", paymentId).update();
    }

    public void pendingErp(long saleId) {
        jdbc.sql("UPDATE sales SET status = 'PENDING_ERP', integration_status = 'PENDING' WHERE id = :saleId")
                .param("saleId", saleId).update();
    }

    private static Payment payment(ResultSet row, int index) throws SQLException {
        long id = row.getLong("id");
        var completedAt = row.getObject("completed_at", LocalDateTime.class);
        var view = new PosPayment(Long.toString(id), row.getString("payment_reference"), row.getString("status"),
                row.getBigDecimal("amount").toPlainString(),
                completedAt == null ? null : completedAt.toInstant(ZoneOffset.UTC));
        return new Payment(id, row.getLong("sales_id"), view);
    }

    public record Sale(String transactionId, String reservationId, String status, String reservationLocation) {
    }

    public record Payment(long id, long saleId, PosPayment view) {
    }
}
