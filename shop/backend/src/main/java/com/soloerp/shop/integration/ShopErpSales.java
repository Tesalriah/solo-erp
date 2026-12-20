package com.soloerp.shop.integration;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import com.soloerp.shop.order.dto.ShopOrder;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
public class ShopErpSales {
    private static final String PATH = "/api/v1/sales";
    private final ShopErpClient erp;
    private final ObjectMapper json;

    ShopErpSales(ShopErpClient erp, ObjectMapper json) {
        this.erp = erp;
        this.json = json;
    }

    // 쓰기 응답 유실 뒤 거래 ID로 먼저 조회하고, 결과가 없으면 같은 키로 전송한다.
    public Result confirm(String key, Confirmation request, boolean recover) {
        try {
            if (recover) {
                var result = find(request.externalTransactionId());
                if (result != null) {
                    return verify(result, request);
                }
            }
            try {
                return verify(erp.request("sales:write", http -> http.post().uri(PATH)
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .body(request), Result.class), request);
            } catch (RestClientResponseException response) {
                if (response.getStatusCode().value() == 409 && "RESERVATION_EXPIRED".equals(code(response))) {
                    throw new ExpiredReservation();
                }
                throw response;
            }
        } catch (RestClientResponseException error) {
            int status = error.getStatusCode().value();
            boolean retry = status >= 500 || status == 408 || status == 429
                    || (status == 409 && "OPERATION_IN_PROGRESS".equals(code(error)));
            throw new Failure("ERP_HTTP_" + status, retry);
        } catch (RestClientException unavailable) {
            throw new Failure("ERP_UNAVAILABLE", true);
        } catch (ShopApiProblem.Failure failure) {
            boolean denied = failure.problem() == ShopApiProblem.ERP_CREDENTIALS_REJECTED;
            throw new Failure(denied ? "ERP_CREDENTIALS_REJECTED" : "ERP_UNAVAILABLE", !denied);
        }
    }

    // 예약이 출고에 소비됐다고 확인한 취소 경합에서는 출고 시각이 반드시 필요하다.
    public Instant shippedAt(String transaction, String reservation, String location) {
        return findShipment(transaction, reservation, location)
                .orElseThrow(() -> new Failure("ERP_SHIPMENT_UNVERIFIED", true));
    }

    // 원거래·예약·장소를 대조하고 확정 대기를 출고가 확인된 응답과 구분한다.
    public Optional<Instant> findShipment(String transaction, String reservation, String location) {
        try {
            var result = find(transaction);
            if (result == null || !"SHOP".equals(result.sourceSystem()) || !transaction.equals(result.externalTransactionId())
                    || !reservation.equals(result.reservationId()) || !location.equalsIgnoreCase(result.locationId())
                    || result.confirmedAt() == null || !confirmedOrShipped(result)
                    || (result.shippedAt() != null && result.shippedAt().isBefore(result.confirmedAt()))) {
                throw new Failure("ERP_SHIPMENT_UNVERIFIED", false);
            }
            return Optional.ofNullable(result.shippedAt());
        } catch (RestClientResponseException error) {
            int status = error.getStatusCode().value();
            throw new Failure("ERP_HTTP_" + status, status >= 500 || status == 408 || status == 429);
        } catch (RestClientException unavailable) {
            throw new Failure("ERP_UNAVAILABLE", true);
        } catch (ShopApiProblem.Failure error) {
            boolean denied = error.problem() == ShopApiProblem.ERP_CREDENTIALS_REJECTED;
            throw new Failure(denied ? "ERP_CREDENTIALS_REJECTED" : "ERP_UNAVAILABLE", !denied);
        }
    }

    private Result find(String transaction) {
        var page = erp.request("sales:read", http -> http.get().uri(uri -> uri.path(PATH)
                .queryParam("sourceSystem", "SHOP").queryParam("externalTransactionId", "{id}")
                .queryParam("size", 2).build(transaction)), SalePage.class);
        if (page.items() == null || page.items().size() > 1 || page.hasNext()) {
            throw new Failure("ERP_SALE_MISMATCH", false);
        }
        return page.items().isEmpty() ? null : page.items().getFirst();
    }

    private String code(RestClientResponseException error) {
        try {
            var body = json.readTree(error.getResponseBodyAsString());
            return body == null ? "" : body.path("code").asString("");
        } catch (JacksonException invalid) {
            return "";
        }
    }

    private static Result verify(Result result, Confirmation request) {
        if (result == null || !"SHOP".equals(result.sourceSystem()) || result.confirmedAt() == null
                || !request.externalTransactionId().equals(result.externalTransactionId())
                || !request.locationId().equalsIgnoreCase(result.locationId())
                || !request.reservationId().equals(result.reservationId()) || !confirmedOrShipped(result)
                || result.items() == null || result.items().size() != request.items().size()
                || !new HashSet<>(result.items()).equals(new HashSet<>(request.items()))) {
            throw new Failure("ERP_SALE_MISMATCH", false);
        }
        return result;
    }

    private static boolean confirmedOrShipped(Result result) {
        return ("CONFIRMED".equals(result.status()) && result.shippedAt() == null)
                || ("SHIPPED".equals(result.status()) && result.shippedAt() != null);
    }

    public record Confirmation(String externalTransactionId, String reservationId, String locationId, String paymentId,
                               Instant paidAt, List<ShopOrder.Line> items) {
    }

    public record Result(String sourceSystem, String externalTransactionId, String reservationId, String locationId,
                         String status, Instant confirmedAt, Instant shippedAt, List<ShopOrder.Line> items) {
    }

    private record SalePage(List<Result> items, boolean hasNext) {
    }

    public static final class Failure extends RuntimeException {
        private final boolean retryable;

        Failure(String code, boolean retryable) {
            super(code);
            this.retryable = retryable;
        }

        public boolean retryable() {
            return retryable;
        }
    }

    public static final class ExpiredReservation extends RuntimeException {
    }
}