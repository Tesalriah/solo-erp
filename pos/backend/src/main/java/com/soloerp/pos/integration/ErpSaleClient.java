package com.soloerp.pos.integration;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;

import com.soloerp.pos.sales.dto.PosSale;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class ErpSaleClient {
    private static final String PATH = "/api/v1/sales";
    private final ErpClient erp;

    ErpSaleClient(ErpClient erp) {
        this.erp = erp;
    }

    // 재시도 시 채널 거래 식별자로 먼저 조회해 응답 유실을 복구한다.
    public Instant sync(String key, Confirm sale, boolean lookUpFirst) {
        try {
            if (lookUpFirst) {
                var page = erp.get("sales:read", uri -> uri.path(PATH)
                        .queryParam("sourceSystem", "POS").queryParam("externalTransactionId", "{id}")
                        .queryParam("size", 2).build(sale.externalTransactionId()), SalePage.class);
                if (page == null || page.items() == null || page.items().size() > 1 || page.hasNext()) {
                    throw new Failure("ERP_SALE_MISMATCH", false);
                }
                if (!page.items().isEmpty()) {
                    return verified(page.items().getFirst(), sale);
                }
            }
            return verified(erp.post("sales:write", PATH, key, sale, Result.class), sale);
        } catch (RestClientResponseException failure) {
            throw httpFailure(failure);
        } catch (RestClientException unavailable) {
            if (unavailable.getCause() instanceof RestClientResponseException tokenFailure) {
                throw httpFailure(tokenFailure);
            }
            throw new Failure("ERP_UNAVAILABLE", true);
        }
    }

    private static Failure httpFailure(RestClientResponseException failure) {
        int status = failure.getStatusCode().value();
        boolean retryable = failure.getStatusCode().is5xxServerError() || status == 429 || status == 408;
        return new Failure("ERP_HTTP_" + status, retryable);
    }

    private static Instant verified(Result result, Confirm sale) {
        if (result == null || !"POS".equals(result.sourceSystem()) || !"COMPLETED".equals(result.status())
                || !sale.externalTransactionId().equals(result.externalTransactionId())
                || !sale.locationId().equalsIgnoreCase(result.locationId())
                || !sale.reservationId().equals(result.reservationId()) || result.confirmedAt() == null
                || result.items() == null || result.items().size() != sale.items().size()
                || !new HashSet<>(result.items()).equals(new HashSet<>(sale.items()))) {
            throw new Failure("ERP_SALE_MISMATCH", false);
        }
        return result.confirmedAt();
    }

    /** ERP 확정에 필요한 결제 시각과 주문 품목은 생성 뒤 같은 값으로 재전송한다. */
    public record Confirm(String externalTransactionId, String reservationId, String locationId, String paymentId,
                          Instant paidAt, List<PosSale.Line> items) {
    }

    private record Result(String sourceSystem, String externalTransactionId, String reservationId, String locationId,
                          String status, Instant confirmedAt, List<PosSale.Line> items) {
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
}
