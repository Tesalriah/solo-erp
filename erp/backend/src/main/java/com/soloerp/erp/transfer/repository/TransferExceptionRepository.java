package com.soloerp.erp.transfer.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.transfer.dto.TransferException;
import com.soloerp.erp.transfer.dto.TransferExceptionCreate;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class TransferExceptionRepository {
    private static final String EXCEPTION = """
            SELECT e.id,e.exception_code,e.request_hash,e.decision_hash,e.exception_type,e.quantity,e.reason,e.status,
                   e.requested_by_employee_id,e.decided_by_employee_id,t.transfer_number,v.sku_code
            FROM stock_transfer_exception e JOIN stock_transfer t ON t.id=e.transfer_id
            JOIN stock_transfer_item i ON i.id=e.transfer_item_id JOIN product_variant v ON v.id=i.product_variant_id
            WHERE e.transfer_id=:transfer
            """;
    private final JdbcClient jdbc;

    TransferExceptionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Entry(long id, long requester, String requestHash, String decisionHash, TransferException response) {
    }

    public record Item(long id, long variant, long transit, long excess) {
    }

    // 초과 실측 합계에서 이미 별도로 승인한 초과 조정만 차감한다.
    public Optional<Item> item(long transfer, String sku) {
        return jdbc.sql("""
                SELECT i.id,v.id AS variant_id,i.shipped_quantity-i.received_quantity-i.approved_loss_quantity AS transit,
                       COALESCE((SELECT SUM(e.observed_quantity-e.confirmed_quantity) FROM stock_transfer_event e
                                   WHERE e.transfer_item_id=i.id AND e.event_type='ARRIVAL'),0)
                       - COALESCE((SELECT SUM(x.quantity) FROM stock_transfer_exception x
                                   WHERE x.transfer_item_id=i.id AND x.exception_type='EXCESS_ADJUSTMENT'
                                     AND x.status='APPROVED'),0) AS excess
                FROM stock_transfer_item i JOIN product_variant v ON v.id=i.product_variant_id
                WHERE i.stock_transfer_id=:transfer AND v.sku_code=:sku AND i.shipped_quantity>0
                """).param("transfer", transfer).param("sku", sku)
                .query((r, n) -> new Item(r.getLong("id"), r.getLong("variant_id"), r.getLong("transit"), r.getLong("excess")))
                .optional();
    }

    public void add(String code, long transfer, long item, long employee, TransferExceptionCreate input, String hash) {
        jdbc.sql("""
                INSERT INTO stock_transfer_exception (exception_code,transfer_id,transfer_item_id,request_id,request_hash,
                                                      exception_type,quantity,reason,status,requested_by_employee_id,requested_at)
                VALUES (:code,:transfer,:item,:request,:hash,:type,:quantity,:reason,'PENDING_APPROVAL',:employee,UTC_TIMESTAMP(6))
                """).param("code", code).param("transfer", transfer).param("item", item).param("request", input.exceptionRequestId())
                .param("hash", hash).param("type", input.type().name()).param("quantity", input.quantity())
                .param("reason", input.reason()).param("employee", employee).update();
    }

    public Optional<Entry> byRequest(long transfer, String request) {
        return jdbc.sql(EXCEPTION + " AND e.request_id=:request")
                .param("transfer", transfer).param("request", request).query(TransferExceptionRepository::entry).optional();
    }

    public Optional<Entry> byCode(long transfer, String code) {
        return jdbc.sql(EXCEPTION + " AND e.exception_code=:code")
                .param("transfer", transfer).param("code", code).query(TransferExceptionRepository::entry).optional();
    }

    public List<TransferException> list(long transfer, Search page) {
        return jdbc.sql(EXCEPTION + " ORDER BY e.requested_at DESC,e.id DESC LIMIT :limit OFFSET :offset")
                .param("transfer", transfer).param("limit", page.size() + 1).param("offset", page.offset())
                .query((r, n) -> entry(r, n).response()).list();
    }

    public void decide(long id, long employee, String status, String hash) {
        jdbc.sql("""
                UPDATE stock_transfer_exception SET status=:status,decided_by_employee_id=:employee,decision_hash=:hash
                WHERE id=:id
                """).param("id", id).param("employee", employee).param("status", status).param("hash", hash).update();
    }

    public void approveLoss(long line, int quantity) {
        jdbc.sql("""
                UPDATE stock_transfer_item SET approved_loss_quantity=approved_loss_quantity+:quantity WHERE id=:line
                """).param("line", line).param("quantity", quantity).update();
    }

    public void recordAdjustment(Entry entry, long line, long employee, String reason) {
        var result = entry.response();
        jdbc.sql("""
                INSERT INTO stock_transfer_event (exception_id,transfer_item_id,event_type,observed_quantity,
                                                  confirmed_quantity,actor_employee_id,approved_by_employee_id,reason,occurred_at)
                VALUES (:exception,:line,:type,:quantity,:quantity,:requester,:employee,:reason,UTC_TIMESTAMP(6))
                """).param("exception", entry.id()).param("line", line).param("type", result.type())
                .param("quantity", result.quantity()).param("requester", entry.requester()).param("employee", employee)
                .param("reason", reason).update();
    }

    private static Entry entry(ResultSet r, int n) throws SQLException {
        long requester = r.getLong("requested_by_employee_id");
        String status = r.getString("status");
        Long approver = r.getObject("decided_by_employee_id", Long.class);
        var response = new TransferException(r.getString("exception_code"), r.getString("transfer_number"),
                r.getString("sku_code"), r.getString("exception_type"), r.getInt("quantity"), r.getString("reason"),
                status, Long.toString(requester), "APPROVED".equals(status) && approver != null ? approver.toString() : null);
        return new Entry(r.getLong("id"), requester, r.getString("request_hash"), r.getString("decision_hash"), response);
    }
}
