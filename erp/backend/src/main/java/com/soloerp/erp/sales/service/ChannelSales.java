package com.soloerp.erp.sales.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

import com.soloerp.erp.idempotency.repository.OperationMemos;
import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.audit.repository.AuditLog;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.integrationauth.security.ChannelAccess;
import com.soloerp.erp.inventory.repository.StockHistoryRepository;
import com.soloerp.erp.inventory.service.InventoryWrites;
import com.soloerp.erp.reservation.repository.ReservationRepository;
import com.soloerp.erp.reservation.repository.ReservationRepository.Line;
import com.soloerp.erp.sales.dto.IntegratedSale;
import com.soloerp.erp.sales.dto.SaleConfirm;
import com.soloerp.erp.sales.dto.SaleLine;
import com.soloerp.erp.sales.repository.SaleRepository;
import com.soloerp.erp.sales.repository.SaleRepository.Row;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
public class ChannelSales {
    private static final String CONFIRM = "SALE_CONFIRM";

    private final SaleRepository sales;
    private final OperationMemos memos;
    private final StockHistoryRepository history;
    private final AuditLog audit;
    private final ReservationRepository reservations;
    private final InventoryWrites writes;
    private final ObjectMapper json;

    ChannelSales(SaleRepository sales, ReservationRepository reservations, InventoryWrites writes, ObjectMapper json,
                 OperationMemos memos, StockHistoryRepository history, AuditLog audit) {
        this.sales = sales;
        this.memos = memos;
        this.history = history;
        this.audit = audit;
        this.reservations = reservations;
        this.writes = writes;
        this.json = json;
    }

    public IntegratedSale confirm(Jwt channel, String headerKey, SaleConfirm input, String traceId) {
        String source = ChannelAccess.requireSalesChannel(channel);
        String location = ChannelAccess.requireLocation(channel, input.locationId());
        var normalized = new SaleConfirm(input.externalTransactionId(), input.reservationId(), location,
                input.paymentId(), input.paidAt(), input.items());
        return writes.transact(() -> confirm(channel.getSubject(), source, InventoryWrites.key(headerKey), normalized, traceId));
    }

    private IntegratedSale confirm(String actor, String source, String key, SaleConfirm input, String traceId) {
        String hash = writes.hash(input);
        var memo = memos.lockMemo(source, CONFIRM, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), IntegratedSale.class);
        }

        // 취소와 만료도 예약 행을 같은 방식으로 잠그므로 완료된 상태를 확인하고 수량을 처리한다.
        var reservation = reservations.byCode(source, input.reservationId(), true).orElseThrow(ChannelSales::missing);
        if (!reservation.locationCode().equalsIgnoreCase(input.locationId())) {
            throw new AccessDeniedException("지정한 장소의 예약만 확정할 수 있습니다.");
        }
        if (!reservation.externalId().equalsIgnoreCase(input.externalTransactionId())) {
            throw conflict("예약의 원거래가 결제 거래와 일치하지 않습니다.");
        }

        var existing = sales.byExternal(source, input.externalTransactionId());
        if (existing.isPresent()) {
            InventoryWrites.verifyHash(hash, existing.get().hash());
            return complete(source, key, existing.get());
        }

        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if ("SHOP".equals(source) && ("EXPIRED".equals(reservation.status()) || ("ACTIVE".equals(reservation.status())
                && reservation.expiresAt() != null && !reservation.expiresAt().isAfter(now)))) {
            throw new ApiProblem(HttpStatus.CONFLICT, "RESERVATION_EXPIRED", "결제에 사용한 예약이 만료됐습니다.");
        }
        if (!"ACTIVE".equals(reservation.status())) {
            throw conflict("현재 상태에서는 예약을 결제 확정할 수 없습니다.");
        }

        var lines = reservations.lines(List.of(reservation.id()));
        verifyQuantities(lines, input.items());
        String code = "SAL-" + UUID.randomUUID();
        sales.add(code, source, hash, reservation.id(), reservation.locationId(), input, now);
        Row sale = sales.byExternal(source, input.externalTransactionId()).orElseThrow(ChannelSales::missing);
        var variants = lines.stream().collect(Collectors.toMap(
                line -> line.skuCode().toUpperCase(Locale.ROOT), Line::variantId));
        for (SaleLine item : input.items()) {
            sales.addLine(sale.id(), variants.get(item.skuId()), item);
        }
        if ("POS".equals(source)) {
            // 예약 생성·해제와 같은 상품 순서로 갱신해 여러 거래가 겹칠 때 잠금 경합을 줄인다.
            for (Line line : lines) {
                if (!reservations.consume(line.inventoryId(), line.quantity())) {
                    throw conflict("판매를 확정할 수 있는 예약 수량이 부족합니다.");
                }
                history.record(line.inventoryId(), "POS_SALE_CONSUMED", code, -line.quantity(), -line.quantity());
            }
            reservations.settle(reservation.id(), "CONSUMED", now);
        } else {
            reservations.settle(reservation.id(), "CONFIRMED", now);
        }
        // 새로 확정된 판매만 재고·매출과 같은 트랜잭션에 감사 기록을 남긴다.
        audit.recordSuccess("SERVICE_CLIENT", actor, CONFIRM, "SALE", code, traceId);
        return complete(source, key, sale);
    }

    private static void verifyQuantities(List<Line> reserved, List<SaleLine> sold) {
        var expected = reserved.stream().collect(Collectors.toMap(
                line -> line.skuCode().toUpperCase(Locale.ROOT), line -> (long) line.quantity()));
        var submitted = sold.stream().collect(Collectors.groupingBy(SaleLine::skuId, Collectors.summingLong(SaleLine::quantity)));
        if (!expected.equals(submitted)) {
            throw conflict("판매 품목과 수량은 예약에 포함된 품목과 수량과 일치해야 합니다.");
        }
    }

    private IntegratedSale complete(String source, String key, Row sale) {
        var result = sales.response(sale);
        memos.complete(source, CONFIRM, key, 201, json.writeValueAsString(result));
        return result;
    }

    @Transactional(readOnly = true)
    public Page<IntegratedSale> list(Jwt channel, String requestedSource, String externalId, Search page) {
        String source = ChannelAccess.requireSalesChannel(channel);
        if (requestedSource != null && !requestedSource.equals(source)) {
            throw new AccessDeniedException("호출 채널의 판매만 조회할 수 있습니다.");
        }
        if (externalId == null) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "externalTransactionId를 입력해 주세요.");
        }
        String code = CatalogInput.code(externalId, "externalTransactionId");
        var locations = channel.getClaimAsStringList("locations");
        var results = locations == null || locations.isEmpty() || page.page() > 0
                ? List.<IntegratedSale>of()
                : sales.visible(source, locations, code, null).map(sales::response).stream().toList();
        return new Page<>(results, page.page(), page.size(), false);
    }

    @Transactional(readOnly = true)
    public IntegratedSale detail(Jwt channel, String saleId) {
        String source = ChannelAccess.requireSalesChannel(channel);
        String code = CatalogInput.code(saleId, "saleId");
        var locations = channel.getClaimAsStringList("locations");
        if (locations == null || locations.isEmpty()) {
            throw missing();
        }
        return sales.visible(source, locations, null, code).map(sales::response).orElseThrow(ChannelSales::missing);
    }

    private static ApiProblem conflict(String message) {
        return new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", message);
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "결제에 연결된 예약 또는 판매를 찾을 수 없습니다.");
    }
}
