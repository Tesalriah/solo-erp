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

    // 예약 해제는 고정 키로 재전송한다. 충돌 시에는 원 예약이 출고에 사용됐는지 확인한다.
    public boolean release(String key, String id, String transaction, String location) {
        try {
            try {
                erp.delete("reservations:write", http -> http.delete().uri(PATH + "/{id}", id)
                        .header("Idempotency-Key", key));
                return true;
            } catch (RestClientResponseException conflict) {
                if (conflict.getStatusCode().value() != 409 || !"STATE_CONFLICT".equals(errorCode(conflict))) {
                    throw conflict;
                }
                var result = erp.request("reservations:read", http -> http.get().uri(PATH + "/{id}", id), Reservation.class);
                if (!id.equals(result.reservationId()) || !transaction.equals(result.externalTransactionId())
                        || !location.equalsIgnoreCase(result.locationId()) || !"CONSUMED".equals(result.status())) {
                    throw new ReleaseFailure("ERP_RESERVATION_STATE_CONFLICT", false);
                }
                return false;
            }
        } catch (RestClientResponseException error) {
            int status = error.getStatusCode().value();
            throw new ReleaseFailure("ERP_HTTP_" + status, status >= 500 || status == 408 || status == 429
                    || (status == 409 && "OPERATION_IN_PROGRESS".equals(errorCode(error))));
        } catch (RestClientException unavailable) {
            throw new ReleaseFailure("ERP_UNAVAILABLE", true);
        } catch (Failure failure) {
            boolean denied = failure.problem() == ShopApiProblem.ERP_CREDENTIALS_REJECTED;
            throw new ReleaseFailure(denied ? "ERP_CREDENTIALS_REJECTED" : "ERP_UNAVAILABLE", !denied);
        }
    }

    private String errorCode(RestClientResponseException response) {
        try {
            var body = json.readTree(response.getResponseBodyAsString());
            return body == null ? "" : body.path("code").asString("");
        } catch (JacksonException invalid) {
            return "";
        }
    }

    public static final class ReleaseFailure extends RuntimeException {
        private final boolean retryable;

        ReleaseFailure(String code, boolean retryable) {
            super(code);
            this.retryable = retryable;
        }

        public boolean retryable() {
            return retryable;
        }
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
        String code = errorCode(upstream);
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