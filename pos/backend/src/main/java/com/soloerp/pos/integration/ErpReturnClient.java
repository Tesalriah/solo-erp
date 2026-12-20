package com.soloerp.pos.integration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Locale;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.soloerp.pos.sales.dto.PosReturn;
import com.soloerp.pos.web.PosApiProblem;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
public class ErpReturnClient {
    private static final String PATH = "/api/v1/returns";
    private static final Set<String> STATUSES = Set.of("REQUESTED", "INSPECTED", "REJECTED", "REFUND_PENDING", "REFUNDED");
    private final ErpClient erp;
    private final ObjectMapper json;

    ErpReturnClient(ErpClient erp, ObjectMapper json) {
        this.erp = erp;
        this.json = json;
    }

    public Result submit(long localId, Register request) {
        try {
            return verified(erp.post("returns:write", PATH, "pos-return-" + localId, request, Result.class));
        } catch (RestClientResponseException rejected) {
            if (rejected.getStatusCode().value() == 409) {
                String code;
                try {
                    code = json.readTree(rejected.getResponseBodyAsString()).path("code").asString();
                } catch (tools.jackson.core.JacksonException invalid) {
                    throw PosApiProblem.ERP_UNAVAILABLE.exception();
                }
                switch (code) {
                    case "RETURN_WINDOW_EXPIRED" -> throw PosApiProblem.RETURN_WINDOW_EXPIRED.exception();
                    case "QUANTITY_LIMIT_EXCEEDED" -> throw PosApiProblem.RETURN_QUANTITY_EXCEEDED.exception();
                    case "IDEMPOTENCY_CONFLICT" -> throw PosApiProblem.SALE_CONFLICT.exception();
                    case "STATE_CONFLICT" -> throw PosApiProblem.SALE_STATE_CONFLICT.exception();
                    default -> throw PosApiProblem.ERP_UNAVAILABLE.exception();
                }
            }
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        } catch (RestClientException unavailable) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    // 업무 ID로 기존 반품을 찾은 뒤 신규 전송 여부를 결정한다.
    public Optional<Result> find(String reference) {
        try {
            var page = erp.get("returns:read", uri -> uri.path(PATH).queryParam("externalReturnId", "{reference}")
                    .queryParam("size", 2).build(reference), Results.class);
            if (page == null || page.items() == null || page.items().size() > 1 || page.hasNext()) {
                throw PosApiProblem.ERP_UNAVAILABLE.exception();
            }
            return page.items().isEmpty() ? Optional.empty() : Optional.of(verified(page.items().getFirst()));
        } catch (RestClientException unavailable) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    public Result detail(String id) {
        try {
            return verified(erp.get("returns:read", uri -> uri.path(PATH).pathSegment("{id}").build(id), Result.class));
        } catch (RestClientException unavailable) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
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
                var refunds = erp.get("returns:read", uri -> uri.path(PATH)
                        .pathSegment("{id}", "refund-confirmations").queryParam("page", index).queryParam("size", 100)
                        .build(result.returnId()), RefundPage.class);
                if (refunds == null || refunds.items() == null || (refunds.hasNext() && refunds.items().isEmpty())) {
                    throw PosApiProblem.ERP_UNAVAILABLE.exception();
                }
                for (var refund : refunds.items()) {
                    if (refund == null || refund.refundId() == null || !result.returnId().equals(refund.returnId())
                            || !seen.add(refund.refundId()) || refund.items() == null || refund.items().isEmpty()) {
                        throw PosApiProblem.ERP_UNAVAILABLE.exception();
                    }
                    for (var line : refund.items()) {
                        if (line == null || line.externalItemId() == null
                                || !accepted.contains(line.externalItemId().toUpperCase(Locale.ROOT)) || line.amount() == null
                                || !line.amount().matches("0|[1-9][0-9]{0,14}")) {
                            throw PosApiProblem.ERP_UNAVAILABLE.exception();
                        }
                        if (amounts.putIfAbsent(line.externalItemId().toUpperCase(Locale.ROOT), new BigDecimal(line.amount())) != null) {
                            throw PosApiProblem.ERP_UNAVAILABLE.exception();
                        }
                    }
                }
                more = refunds.hasNext();
            } while (more);
            return Map.copyOf(amounts);
        } catch (RestClientException failed) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    // 불명확한 결과는 같은 환불 식별자로 조회한 뒤 전송한다.
    public String confirmRefund(String returnId, RefundSubmission request, boolean recover) {
        if (returnId == null || !returnId.matches("RET-[A-Za-z0-9_-]{1,60}")) {
            throw new RefundFailure("ERP_REFUND_MISMATCH", false);
        }
        try {
            if (recover) {
                var page = erp.get("returns:read", uri -> uri.path(PATH)
                        .pathSegment("{id}", "refund-confirmations").queryParam("externalRefundId", "{refund}")
                        .queryParam("size", 2).build(returnId, request.externalRefundId()), RefundPage.class);
                if (page == null || page.items() == null || page.items().size() > 1 || page.hasNext()) {
                    throw new RefundFailure("ERP_REFUND_MISMATCH", false);
                }
                if (!page.items().isEmpty()) {
                    return verifyRefund(returnId, request, page.items().getFirst());
                }
            }
            var refund = erp.post("returns:write", PATH + "/" + returnId + "/refund-confirmations",
                    request.externalRefundId(), request, Refund.class);
            return verifyRefund(returnId, request, refund);
        } catch (RestClientResponseException failure) {
            int status = failure.getStatusCode().value();
            boolean retry = status >= 500 || status == 408 || status == 429
                    || (status == 409 && "OPERATION_IN_PROGRESS".equals(code(failure)));
            throw new RefundFailure("ERP_HTTP_" + status, retry);
        } catch (RestClientException failure) {
            var response = failure.getCause() instanceof RestClientResponseException denied ? denied : null;
            int status = response == null ? 0 : response.getStatusCode().value();
            boolean rejected = status == 400 || status == 401 || status == 403;
            throw new RefundFailure(rejected ? "ERP_CREDENTIALS_REJECTED" : "ERP_UNAVAILABLE", !rejected);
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

    private static Result verified(Result result) {
        if (result == null || result.returnId() == null || !"POS".equals(result.sourceSystem())
                || result.status() == null || !STATUSES.contains(result.status())
                || result.requestedAt() == null || result.items() == null || result.items().isEmpty()) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
        return result;
    }

    public record Register(String externalReturnId, String externalTransactionId, Instant requestedAt,
                           List<PosReturn.Item> items) {
    }

    public record Result(String returnId, String externalReturnId, String externalTransactionId, String sourceSystem,
                         String locationId, String status, Instant requestedAt, Instant inspectedAt, List<PosReturn.Line> items) {
    }

    private record Results(List<Result> items, boolean hasNext) {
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
