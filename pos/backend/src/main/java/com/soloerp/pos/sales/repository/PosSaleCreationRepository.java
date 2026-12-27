package com.soloerp.pos.sales.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import com.soloerp.pos.auth.repository.PosAccountRepository.StoreScope;
import com.soloerp.pos.sales.dto.PosSale;
import com.soloerp.pos.sales.dto.PosSaleCreate;
import com.soloerp.pos.web.PosApiProblem;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class PosSaleCreationRepository {
    private static final String COMMAND = """
            SELECT s.id, s.store_id, k.request_hash, k.erp_location_code, s.erp_reservation_id,
                (s.erp_reservation_confirmed_at >= UTC_TIMESTAMP(6) - INTERVAL 7 DAY) AS replay
            FROM sale_creation_key k JOIN sales s ON s.id = k.sale_id
            """;

    private final JdbcClient jdbc;

    PosSaleCreationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Command> byKey(long storeId, String key) {
        return jdbc.sql(COMMAND + " WHERE k.store_id = :storeId AND k.request_key = :key")
                .param("storeId", storeId).param("key", key)
                .query(PosSaleCreationRepository::command).optional();
    }

    /** 거래 키의 유일성은 POS 전체에 적용하며 응답하기 전에 세션 매장과 대조한다. */
    public Optional<Command> byTransaction(String clientSaleId) {
        return jdbc.sql(COMMAND + " WHERE s.external_transaction_id = :clientSaleId LIMIT 1")
                .param("clientSaleId", clientSaleId).query(PosSaleCreationRepository::command).optional();
    }

    public List<String> activeTerminalCodes(long storeId) {
        return jdbc.sql("SELECT code FROM terminal WHERE store_id = :storeId AND active = TRUE ORDER BY code")
                .param("storeId", storeId).query(String.class).list();
    }

    public long terminal(long storeId, String terminalCode) {
        return jdbc.sql("SELECT id FROM terminal WHERE store_id = :storeId AND code = :code AND active = TRUE")
                .param("storeId", storeId).param("code", terminalCode).query(Long.class).optional()
                .orElseThrow(PosApiProblem.FORBIDDEN::exception);
    }

    /** 판매와 가격 스냅샷, 최초 요청 키는 같은 POS DB 트랜잭션에서 저장한다. */
    public Command insert(StoreScope scope, PosSaleCreate request, String key, String hash, List<PosSale.Line> lines) {
        var generated = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO sales (store_id, employee_id, terminal_id, external_transaction_id,
                    status, integration_status, created_at)
                VALUES (:storeId, :employeeId, :terminalId, :transaction, 'PENDING_PAYMENT', 'PENDING', UTC_TIMESTAMP(6))
                """).param("storeId", scope.storeId()).param("employeeId", scope.employeeId())
                .param("terminalId", terminal(scope.storeId(), request.terminalId()))
                .param("transaction", request.clientSaleId()).update(generated, "id");
        long saleId = generated.getKey().longValue();
        for (var line : lines) {
            jdbc.sql("""
                    INSERT INTO sales_item (sales_id, external_item_id, sku_code, product_name, quantity,
                        unit_price, discount_amount, paid_amount)
                    VALUES (:saleId,:item,:sku,:productName,:quantity,:unitPrice,:discount,:paid)
                    """).param("saleId", saleId).param("item", line.externalItemId()).param("sku", line.skuId())
                    .param("productName", line.productName()).param("quantity", line.quantity())
                    .param("unitPrice", new BigDecimal(line.unitPrice())).param("discount", new BigDecimal(line.discountAmount()))
                    .param("paid", new BigDecimal(line.paidAmount())).update();
        }
        var command = new Command(saleId, scope.storeId(), hash, scope.erpLocationCode(), null, false);
        register(key, command);
        return command;
    }

    public void register(String key, Command command) {
        jdbc.sql("""
                INSERT INTO sale_creation_key (store_id, request_key, sale_id, request_hash, erp_location_code)
                VALUES (:storeId, :key, :saleId, :hash, :locationCode)
                """).param("storeId", command.storeId()).param("key", key).param("saleId", command.saleId())
                .param("hash", command.hash()).param("locationCode", command.locationCode()).update();
    }

    // 동시 재시도가 같은 예약을 수신해도 최초 확인 시각을 한 번만 기록한다.
    public void confirm(Command command, String reservationId) {
        int updated = jdbc.sql("""
                UPDATE sales SET erp_reservation_id = :reservationId, erp_reservation_confirmed_at = UTC_TIMESTAMP(6)
                WHERE id = :saleId AND store_id = :storeId AND erp_reservation_id IS NULL
                """).param("reservationId", reservationId).param("saleId", command.saleId())
                .param("storeId", command.storeId()).update();
        if (updated == 0) {
            String existing = jdbc.sql("SELECT erp_reservation_id FROM sales WHERE id = :saleId AND store_id = :storeId")
                    .param("saleId", command.saleId()).param("storeId", command.storeId()).query(String.class).single();
            if (!reservationId.equals(existing)) {
                throw PosApiProblem.SALE_CONFLICT.exception();
            }
        }
    }

    private static Command command(ResultSet row, int number) throws SQLException {
        return new Command(row.getLong("id"), row.getLong("store_id"), row.getString("request_hash"),
                row.getString("erp_location_code"), row.getString("erp_reservation_id"), row.getBoolean("replay"));
    }

    /** 최초 판매와 ERP 매장 매핑을 이후 재시도에도 사용한다. */
    public record Command(long saleId, long storeId, String hash, String locationCode, String reservationId,
                          boolean replay) {
    }
}
