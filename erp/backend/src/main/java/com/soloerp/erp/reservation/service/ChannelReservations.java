package com.soloerp.erp.reservation.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

import com.soloerp.erp.idempotency.repository.OperationMemos;
import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.integrationauth.security.ChannelAccess;
import com.soloerp.erp.inventory.repository.StockHistoryRepository;
import com.soloerp.erp.inventory.service.InventoryWrites;
import com.soloerp.erp.reservation.dto.ReservationRequest;
import com.soloerp.erp.reservation.dto.ReservationResponse;
import com.soloerp.erp.reservation.repository.ReservationRepository;
import com.soloerp.erp.reservation.repository.ReservationRepository.Row;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import tools.jackson.databind.ObjectMapper;

@Service
public class ChannelReservations {
    private static final String CREATE = "RESERVATION_CREATE";
    private static final String RELEASE = "RESERVATION_RELEASE";
    private final OperationMemos memos;
    private final StockHistoryRepository history;
    private final ReservationRepository repo;
    private final ObjectMapper json;
    private final ReservationViews views;
    private final InventoryWrites writes;

    ChannelReservations(ReservationRepository repo, ObjectMapper json, InventoryWrites writes, ReservationViews views, OperationMemos memos, StockHistoryRepository history) {
        this.repo = repo;
        this.memos = memos;
        this.history = history;
        this.json = json;
        this.views = views;
        this.writes = writes;
    }

    public ReservationResponse create(Jwt jwt, String key, ReservationRequest input) {
        String source = source(jwt);
        String locationCode = ChannelAccess.requireLocation(jwt, input.locationId());
        var normalized = new ReservationRequest(input.reservationRequestId(), input.externalTransactionId(), locationCode, input.items());
        return writes.transact(() -> create(source, InventoryWrites.key(key), normalized));
    }

    private ReservationResponse create(String source, String key, ReservationRequest input) {
        String hash = writes.hash(input);
        var memo = memos.lockMemo(source, CREATE, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), ReservationResponse.class);
        }
        var existing = repo.byRequest(source, input.reservationRequestId());
        if (existing.isPresent()) {
            InventoryWrites.verifyHash(hash, existing.get().hash());
            return completeCreate(source, key, existing.get());
        }

        var location = repo.activeLocation(input.locationId()).orElseThrow(() ->
                new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "활성 장소를 찾을 수 없습니다."));
        if (!(source.equals("SHOP") ? "WAREHOUSE" : "STORE").equals(location.type())) {
            throw new AccessDeniedException("호출 채널에 허용된 장소 유형이 아닙니다.");
        }

        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        // 만료 작업이 아직 실행되지 않았어도 같은 거래에 만료 예약만 남아 있다면 먼저 해제한다.
        repo.lockActive(source, input.externalTransactionId()).ifPresent(active -> {
            if (active.locationId() == location.id() && isExpired(active, now)) {
                close(active, "EXPIRED");
            }
        });
        String code = "RSV-" + UUID.randomUUID();
        repo.tryAdd(code, source, input.reservationRequestId(), input.externalTransactionId(), hash,
                location.id(), now, source.equals("SHOP") ? now.plus(10, ChronoUnit.MINUTES) : null);
        var row = repo.byRequest(source, input.reservationRequestId()).orElseThrow(() ->
                new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", "같은 거래에 유효한 예약이 이미 있습니다."));
        InventoryWrites.verifyHash(hash, row.hash());
        if (code.equals(row.code())) {
            allocate(row, input.items());
        }
        return completeCreate(source, key, row);
    }

    private ReservationResponse completeCreate(String source, String key, Row row) {
        var result = views.detail(row);
        memos.complete(source, CREATE, key, 201, json.writeValueAsString(result));
        return result;
    }

    private void allocate(Row row, List<ReservationRequest.Item> items) {
        var quantities = items.stream().collect(Collectors.toMap(ReservationRequest.Item::skuId, ReservationRequest.Item::quantity));
        var candidates = repo.candidates(row.locationId(), items.stream().map(ReservationRequest.Item::skuId).toList());
        if (candidates.size() != items.size()) {
            throw new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "장소의 SKU 재고를 찾을 수 없습니다.");
        }
        for (var candidate : candidates) {
            int quantity = quantities.get(candidate.skuCode().toUpperCase(Locale.ROOT));
            if (!repo.allocate(candidate.inventoryId(), quantity)) {
                String failure = repo.allocationFailure(candidate.inventoryId());
                throw new ApiProblem(HttpStatus.CONFLICT, failure, "요청한 상품을 예약할 수 없습니다.");
            }
            repo.addLine(row.id(), candidate.inventoryId(), quantity);
            history.record(candidate.inventoryId(), "RESERVATION_CREATE", row.code(), quantity);
        }
    }

    public ReservationResponse detail(Jwt jwt, String code) {
        var row = repo.byCode(source(jwt), CatalogInput.code(code, "reservationId"), false).orElseThrow(ChannelReservations::missing);
        ChannelAccess.requireLocation(jwt, row.locationCode());
        return views.detail(row);
    }

    public Page<ReservationResponse> list(Jwt jwt, String externalId, String requestId, Search page) {
        String source = source(jwt);
        if (externalId == null) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "externalTransactionId를 입력해 주세요.");
        }
        var locations = jwt.getClaimAsStringList("locations");
        if (locations == null || locations.isEmpty()) {
            return new Page<>(List.of(), page.page(), page.size(), false);
        }
        var rows = repo.list(source, locations, CatalogInput.code(externalId, "externalTransactionId"),
                CatalogInput.code(requestId, "reservationRequestId"), page);
        return views.page(rows, page);
    }

    public void release(Jwt jwt, String code, String headerKey) {
        String source = source(jwt);
        String reservationId = CatalogInput.code(code, "reservationId");
        String key = InventoryWrites.key(headerKey);
        writes.transact(() -> {
            var row = repo.byCode(source, reservationId, true).orElseThrow(ChannelReservations::missing);
            ChannelAccess.requireLocation(jwt, row.locationCode());
            String hash = writes.hash(row.code());
            var memo = memos.lockMemo(source, RELEASE, key, hash);
            InventoryWrites.verifyHash(hash, memo.hash());
            if (memo.result() == null) {
                switch (row.status()) {
                    case "ACTIVE" -> close(row, isExpired(row, Instant.now()) ? "EXPIRED" : "RELEASED");
                    case "CONFIRMED" -> close(row, "RELEASED");
                    case "RELEASED", "EXPIRED" -> { /* 종료 상태는 수량을 다시 변경하지 않는다. */ }
                    default -> throw new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", "이미 출고된 예약입니다.");
                }
                memos.complete(source, RELEASE, key, 204, "{}");
            }
            return null;
        });
    }

    public void expireShop(String reservationId) {
        writes.transact(() -> {
            repo.byCode("SHOP", reservationId, true).filter(row -> isExpired(row, Instant.now()))
                    .ifPresent(row -> close(row, "EXPIRED"));
            return null;
        });
    }

    private void close(Row row, String status) {
        for (var line : repo.lines(List.of(row.id()))) {
            if (!repo.release(line.inventoryId(), line.quantity())) {
                throw new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", "예약 수량 상태를 확인해 주세요.");
            }
            history.record(line.inventoryId(), "RESERVATION_" + status, row.code(), -line.quantity());
        }
        repo.changeStatus(row.id(), status);
    }

    private static boolean isExpired(Row row, Instant now) {
        return row.status().equals("ACTIVE") && row.expiresAt() != null && !row.expiresAt().isAfter(now);
    }

    private static String source(Jwt jwt) {
        String source = jwt.getClaimAsString("source_system");
        if (!"POS".equals(source) && !"SHOP".equals(source)) {
            throw new AccessDeniedException("예약 업무에 등록된 서비스 채널이 필요합니다.");
        }
        return source;
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "예약을 찾을 수 없습니다.");
    }
}
