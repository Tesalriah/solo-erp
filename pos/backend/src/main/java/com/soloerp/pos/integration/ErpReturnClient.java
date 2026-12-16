package com.soloerp.pos.integration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.soloerp.pos.sales.dto.PosReturn;
import com.soloerp.pos.web.PosApiProblem;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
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

    public BigDecimal refundedAmount(String id) {
        try {
            var page = erp.get("returns:read", uri -> uri.path(PATH).pathSegment("{id}", "refund-confirmations")
                    .queryParam("size", 100).build(id), Refunds.class);
            if (page == null || page.items() == null || page.hasNext()) {
                throw PosApiProblem.ERP_UNAVAILABLE.exception();
            }
            return page.items().stream().flatMap(refund -> refund.items().stream()).map(line -> new BigDecimal(line.amount()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        } catch (RestClientException | NullPointerException | NumberFormatException unavailable) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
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

    private record Refunds(List<Refund> items, boolean hasNext) {
    }

    private record Refund(List<Amount> items) {
    }

    private record Amount(String amount) {
    }
}
