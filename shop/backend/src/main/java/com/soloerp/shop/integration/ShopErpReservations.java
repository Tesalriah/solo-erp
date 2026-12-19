package com.soloerp.shop.integration;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.soloerp.shop.web.ShopApiProblem;
import com.soloerp.shop.web.ShopApiProblem.Failure;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
public class ShopErpReservations {
    private static final String PATH = "/api/v1/inventory-reservations";
    private final ShopErpClient erp;
    private final ObjectMapper json;

    ShopErpReservations(ShopErpClient erp, ObjectMapper json) {
        this.erp = erp;
        this.json = json;
    }

    // 같은 채널 거래의 응답이 유실됐을 수 있으므로 동일 예약 식별자를 먼저 조회한다.
    public Reservation reserve(String transaction, String location, List<Item> items) {
        var request = new Request(transaction, transaction, location, items);
        var existing = find(request);
        if (existing.isPresent()) {
            return existing.get();
        }

        try {
            return verify(request, erp.request("reservations:write", http -> http.post().uri(PATH)
                    .header("Idempotency-Key", request.reservationRequestId())
                    .contentType(MediaType.APPLICATION_JSON).body(request), Reservation.class));
        } catch (RestClientResponseException upstream) {
            var rejection = knownRejection(upstream);
            if (rejection != null) {
                throw rejection.exception();
            }
        } catch (RestClientException unavailable) {
            // 아래에서 재조회하여 ERP 트랜잭션 반영 여부를 확인한다.
        } catch (Failure unavailable) {
            if (unavailable.problem() != ShopApiProblem.ERP_UNAVAILABLE) {
                throw unavailable;
            }
        }
        return find(request).orElseThrow(ShopApiProblem.ERP_UNAVAILABLE::exception);
    }

    private Optional<Reservation> find(Request request) {
        try {
            var page = erp.request("reservations:read", http -> http.get().uri(uri -> uri.path(PATH)
                    .queryParam("externalTransactionId", request.externalTransactionId())
                    .queryParam("reservationRequestId", request.reservationRequestId())
                    .queryParam("size", 2).build()), ReservationPage.class);
            if (page.items() == null || page.items().size() > 1 || page.hasNext()) {
                throw ShopApiProblem.ERP_UNAVAILABLE.exception();
            }
            return page.items().isEmpty() ? Optional.empty() : Optional.of(verify(request, page.items().getFirst()));
        } catch (RestClientException unavailable) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    private ShopApiProblem knownRejection(RestClientResponseException upstream) {
        try {
            var body = json.readTree(upstream.getResponseBodyAsString());
            String code = body == null ? "" : body.path("code").asString();
            return switch (upstream.getStatusCode().value()) {
                case 404 -> "NOT_FOUND".equals(code) ? ShopApiProblem.ORDER_STOCK_NOT_FOUND : null;
                case 409 -> switch (code) {
                    case "INSUFFICIENT_STOCK" -> ShopApiProblem.ORDER_STOCK_SHORTAGE;
                    case "RESERVATION_ON_HOLD" -> ShopApiProblem.ORDER_STOCK_HELD;
                    case "OPERATION_IN_PROGRESS" -> ShopApiProblem.ORDER_IN_PROGRESS;
                    default -> null;
                };
                default -> null;
            };
        } catch (JacksonException invalid) {
            return null;
        }
    }

    private static Reservation verify(Request request, Reservation result) {
        if (result == null || result.reservationId() == null || !result.reservationId().matches("[A-Za-z0-9_-]{1,64}")
                || !request.reservationRequestId().equals(result.reservationRequestId())
                || !request.externalTransactionId().equals(result.externalTransactionId())
                || !request.locationId().equalsIgnoreCase(result.locationId()) || result.items() == null
                || result.items().stream().anyMatch(item -> item == null || item.skuId() == null)
                || !request.items().equals(result.items().stream().sorted(Comparator.comparing(Item::skuId)).toList())) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        if ("EXPIRED".equals(result.status()) || (result.expiresAt() != null && !result.expiresAt().isAfter(Instant.now()))) {
            throw ShopApiProblem.ORDER_RESERVATION_EXPIRED.exception();
        }
        if (!"ACTIVE".equals(result.status()) || result.expiresAt() == null) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        return result;
    }

    /** ERP에 일괄 예약을 요청하는 품목과 수량이다. */
    public record Item(String skuId, int quantity) {
    }

    public record Reservation(String reservationId, String reservationRequestId, String externalTransactionId,
                              String locationId, String status, List<Item> items, Instant expiresAt) {
    }

    private record Request(String reservationRequestId, String externalTransactionId, String locationId,
                           List<Item> items) {
    }

    private record ReservationPage(List<Reservation> items, boolean hasNext) {
    }
}