package com.soloerp.pos.sales.dto;

import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import com.soloerp.pos.web.PosApiProblem;
import tools.jackson.databind.JsonNode;

/** POS 모의 결제 결과이며 판매의 ERP 확정 상태는 판매 조회에서 확인한다. */
public record PosPayment(String paymentId, String clientPaymentId, String status, String amount, Instant completedAt) {
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public static String request(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1 || !body.path("clientPaymentId").isString()) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
        return validateReference(body.path("clientPaymentId").asString());
    }

    public static String validateReference(String reference) {
        if (reference != null && !REFERENCE.matcher(reference).matches()) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
        return reference;
    }

    public record Page(List<PosPayment> items, int page, int size, boolean hasNext) {
    }
}
