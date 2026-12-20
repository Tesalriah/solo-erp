package com.soloerp.shop.integration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import com.soloerp.shop.returns.dto.ShopReturn;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
public class ShopErpReturns {
    private static final String PATH = "/api/v1/returns";
    private static final Set<String> STATES = Set.of("REQUESTED", "INSPECTED", "REJECTED", "REFUND_PENDING", "REFUNDED");
    private final ShopErpClient erp;
    private final ObjectMapper json;

    ShopErpReturns(ShopErpClient erp, ObjectMapper json) {
        this.erp = erp;
        this.json = json;
    }

    /** 고객 식별자 대신 채널 반품 ID와 Shop 서버가 최초 접수한 시각을 전송한다. */
    public record Submission(String externalReturnId, String externalTransactionId, Instant requestedAt,
                             List<ShopReturn.Item> items) {
    }

    public Result submit(Submission request) {
        try {
            return verify(erp.request("returns:write", http -> http.post().uri(PATH)
                    .header("Idempotency-Key", request.externalReturnId()).contentType(MediaType.APPLICATION_JSON)
                    .body(request), Result.class));
        } catch (RestClientResponseException failed) {
            if (failed.getStatusCode().value() == 409) {
                throw switch (code(failed)) {
                    case "RETURN_WINDOW_EXPIRED" -> ShopApiProblem.RETURN_WINDOW_EXPIRED.exception();
                    case "QUANTITY_LIMIT_EXCEEDED" -> ShopApiProblem.RETURN_QUANTITY_EXCEEDED.exception();
                    case "IDEMPOTENCY_CONFLICT" -> ShopApiProblem.RETURN_IDEMPOTENCY_CONFLICT.exception();
                    case "STATE_CONFLICT" -> ShopApiProblem.RETURN_STATE_CONFLICT.exception();
                    default -> ShopApiProblem.ERP_UNAVAILABLE.exception();
                };
            }
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        } catch (RestClientException failed) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    // 쓰기 결과를 받지 못했을 때 먼저 최초 채널 반품 ID를 대조한다.
    public Optional<Result> find(String reference) {
        try {
            var page = erp.request("returns:read", http -> http.get().uri(uri -> uri.path(PATH)
                    .queryParam("externalReturnId", "{id}").queryParam("size", 2).build(reference)), ReturnPage.class);
            if (page.items() == null || page.items().size() > 1 || page.hasNext()) {
                throw ShopApiProblem.ERP_UNAVAILABLE.exception();
            }
            return page.items().isEmpty() ? Optional.empty() : Optional.of(verify(page.items().getFirst()));
        } catch (RestClientException failed) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    public Result detail(String id) {
        try {
            return verify(erp.request("returns:read", http -> http.get().uri(PATH + "/{id}", id), Result.class));
        } catch (RestClientException failed) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    public Map<String, BigDecimal> refundedItems(Result result) {
        if (!"REFUND_PENDING".equals(result.status()) && !"REFUNDED".equals(result.status())) {
            return Map.of();
        }
        var accepted = new HashSet<String>();
        for (var line : result.items()) {
            if (line.normalQuantity() + (long) line.defectiveQuantity() > 0) {
                accepted.add(line.externalItemId().toUpperCase(Locale.ROOT));
            }
        }
        try {
            var seen = new HashSet<String>();
            var amounts = new HashMap<String, BigDecimal>();
            boolean more;
            int page = 0;
            do {
                int index = page++;
                var refunds = erp.request("returns:read", http -> http.get().uri(uri -> uri.path(PATH)
                        .pathSegment("{id}", "refund-confirmations").queryParam("page", index).queryParam("size", 100)
                        .build(result.returnId())), RefundPage.class);
                if (refunds.items() == null || (refunds.hasNext() && refunds.items().isEmpty())) {
                    throw ShopApiProblem.ERP_UNAVAILABLE.exception();
                }
                for (var refund : refunds.items()) {
                    if (refund == null || refund.refundId() == null || !result.returnId().equals(refund.returnId())
                            || !seen.add(refund.refundId()) || refund.items() == null || refund.items().isEmpty()) {
                        throw ShopApiProblem.ERP_UNAVAILABLE.exception();
                    }
                    for (var line : refund.items()) {
                        if (line == null || line.externalItemId() == null
                                || !accepted.contains(line.externalItemId().toUpperCase(Locale.ROOT)) || line.amount() == null
                                || !line.amount().matches("0|[1-9][0-9]{0,14}")) {
                            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
                        }
                        if (amounts.putIfAbsent(line.externalItemId().toUpperCase(Locale.ROOT), new BigDecimal(line.amount())) != null) {
                            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
                        }
                    }
                }
                more = refunds.hasNext();
            } while (more);
            return Map.copyOf(amounts);
        } catch (RestClientException failed) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    private static Result verify(Result result) {
        if (result == null || result.returnId() == null || !result.returnId().matches("RET-[1-9][0-9]{0,18}")
                || !"SHOP".equals(result.sourceSystem()) || result.status() == null || !STATES.contains(result.status())
                || result.requestedAt() == null || result.items() == null || result.items().isEmpty()) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        return result;
    }

    // 불명확한 결과는 같은 환불 식별자로 조회한 뒤 전송한다.
    public String confirmRefund(String returnId, RefundSubmission request, boolean recover) {
        try {
            if (recover) {
                var page = erp.request("returns:read", http -> http.get().uri(uri -> uri.path(PATH)
                        .pathSegment("{id}", "refund-confirmations").queryParam("externalRefundId", "{refund}")
                        .queryParam("size", 2).build(returnId, request.externalRefundId())), RefundPage.class);
                if (page.items() == null || page.items().size() > 1 || page.hasNext()) {
                    throw new RefundFailure("ERP_REFUND_MISMATCH", false);
                }
                if (!page.items().isEmpty()) {
                    return verifyRefund(returnId, request, page.items().getFirst());
                }
            }
            var refund = erp.request("returns:write", http -> http.post().uri(PATH + "/{id}/refund-confirmations", returnId)
                    .header("Idempotency-Key", request.externalRefundId()).contentType(MediaType.APPLICATION_JSON)
                    .body(request), Refund.class);
            return verifyRefund(returnId, request, refund);
        } catch (RestClientResponseException failure) {
            int status = failure.getStatusCode().value();
            boolean retry = status >= 500 || status == 408 || status == 429
                    || (status == 409 && "OPERATION_IN_PROGRESS".equals(code(failure)));
            throw new RefundFailure("ERP_HTTP_" + status, retry);
        } catch (RestClientException failure) {
            throw new RefundFailure("ERP_UNAVAILABLE", true);
        } catch (ShopApiProblem.Failure failure) {
            boolean denied = failure.problem() == ShopApiProblem.ERP_CREDENTIALS_REJECTED;
            throw new RefundFailure(denied ? "ERP_CREDENTIALS_REJECTED" : "ERP_UNAVAILABLE", !denied);
        }
    }

    private static String verifyRefund(String returnId, RefundSubmission request, Refund refund) {
        if (refund == null || refund.refundId() == null || !returnId.equals(refund.returnId())
                || !request.externalRefundId().equals(refund.externalRefundId())
                || !request.completedAt().equals(refund.completedAt()) || refund.items() == null
                || request.items().size() != refund.items().size()
                || !new HashSet<>(request.items()).equals(new HashSet<>(refund.items()))) {
            throw new RefundFailure("ERP_REFUND_MISMATCH", false);
        }
        return refund.refundId();
    }

    private String code(RestClientResponseException error) {
        try {
            var body = json.readTree(error.getResponseBodyAsString());
            return body == null ? "" : body.path("code").asString("");
        } catch (JacksonException invalid) {
            return "";
        }
    }

    public record Result(String returnId, String externalReturnId, String externalTransactionId, String sourceSystem,
                         String locationId, String status, Instant requestedAt, Instant inspectedAt, List<ShopReturn.Line> items) {
    }

    private record ReturnPage(List<Result> items, boolean hasNext) {
    }

    private record RefundPage(List<Refund> items, boolean hasNext) {
    }

    private record Refund(String refundId, String returnId, String externalRefundId, Instant completedAt, List<Amount> items) {
    }

    /** Shop 원장에서 완료한 환불의 고정 식별자·시각과 품목별 금액이다. */
    public record RefundSubmission(String externalRefundId, Instant completedAt, List<Amount> items) {
    }

    public record Amount(String externalItemId, String amount) {
    }

    public static final class RefundFailure extends RuntimeException {
        private final boolean retryable;

        RefundFailure(String code, boolean retryable) {
            super(code);
            this.retryable = retryable;
        }

        public boolean retryable() {
            return retryable;
        }
    }
}
