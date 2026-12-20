package com.soloerp.shop.integration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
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

    public BigDecimal refundedAmount(Result result) {
        if (!"REFUND_PENDING".equals(result.status()) && !"REFUNDED".equals(result.status())) {
            return BigDecimal.ZERO;
        }
        var accepted = new HashSet<String>();
        for (var line : result.items()) {
            if (line.normalQuantity() + (long) line.defectiveQuantity() > 0) {
                accepted.add(line.externalItemId().toUpperCase(Locale.ROOT));
            }
        }
        try {
            var seen = new HashSet<String>();
            BigDecimal total = BigDecimal.ZERO;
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
                        total = total.add(new BigDecimal(line.amount()));
                    }
                }
                more = refunds.hasNext();
            } while (more);
            if (total.precision() > 15) {
                throw ShopApiProblem.ERP_UNAVAILABLE.exception();
            }
            return total;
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

    private record Refund(String refundId, String returnId, List<Amount> items) {
    }

    private record Amount(String externalItemId, String amount) {
    }
}
