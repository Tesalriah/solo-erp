package com.soloerp.pos.integration;

import java.util.Comparator;
import java.util.List;

import com.soloerp.pos.sales.dto.PosSaleCreate.Item;
import com.soloerp.pos.web.PosApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import tools.jackson.databind.ObjectMapper;

@Component
public class ErpReservationClient {
    private final ErpClient erp;
    private final ObjectMapper json;

    ErpReservationClient(ErpClient erp, ObjectMapper json) {
        this.erp = erp;
        this.json = json;
    }

    // 로컬 판매 ID에서 파생한 키로 응답 유실이나 중복 호출에도 같은 ERP 예약을 복원한다.
    public String reserve(long saleId, String clientSaleId, String locationId, List<Item> items) {
        String key = "pos-sale-" + saleId;
        var request = new Request(key, clientSaleId, locationId, items);
        Result result;
        try {
            result = erp.post("reservations:write", "/api/v1/inventory-reservations", key, request, Result.class);
        } catch (RestClientResponseException rejected) {
            if (HttpStatus.CONFLICT.equals(rejected.getStatusCode()) || HttpStatus.NOT_FOUND.equals(rejected.getStatusCode())) {
                String code = rejected.getResponseBodyAsString();
                if (!code.isBlank()) {
                    try {
                        var body = json.readTree(code);
                        if ("IDEMPOTENCY_CONFLICT".equals(body.path("code").asString())) {
                            throw PosApiProblem.SALE_CONFLICT.exception();
                        }
                    } catch (tools.jackson.core.JacksonException invalid) {
                        throw PosApiProblem.ERP_UNAVAILABLE.exception();
                    }
                }
                throw PosApiProblem.RESERVATION_REJECTED.exception();
            }
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        } catch (RestClientException unavailable) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
        if (result == null || result.reservationId() == null || !key.equals(result.reservationRequestId())
                || !clientSaleId.equals(result.externalTransactionId()) || !locationId.equalsIgnoreCase(result.locationId())
                || !"ACTIVE".equals(result.status()) || result.items() == null || !items.equals(result.items().stream().sorted(Comparator.comparing(Item::skuId)).toList())) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
        return result.reservationId();
    }

    // 응답 유실 뒤에도 기존 판매에 연결된 예약을 같은 키로 해제한다.
    public void release(long saleId, String reservationId) {
        String key = "pos-sale-cancel-" + saleId;
        try {
            var status = erp.delete("reservations:write", uri -> uri.pathSegment("api", "v1",
                    "inventory-reservations", "{reservationId}").build(reservationId), key);
            if (!HttpStatus.NO_CONTENT.equals(status)) {
                throw PosApiProblem.ERP_UNAVAILABLE.exception();
            }
        } catch (RestClientException failure) {
            var response = failure instanceof RestClientResponseException direct ? direct
                    : failure.getCause() instanceof RestClientResponseException wrapped ? wrapped : null;
            if (response != null && response.getStatusCode().is4xxClientError()
                    && response.getStatusCode().value() != 408 && response.getStatusCode().value() != 429) {
                throw PosApiProblem.SALE_STATE_CONFLICT.exception();
            }
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    private record Request(String reservationRequestId, String externalTransactionId, String locationId, List<Item> items) {
    }

    private record Result(String reservationId, String reservationRequestId, String externalTransactionId,
                          String locationId, String status, List<Item> items) {
    }
}
