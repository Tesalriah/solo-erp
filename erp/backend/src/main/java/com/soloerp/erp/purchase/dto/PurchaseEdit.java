package com.soloerp.erp.purchase.dto;

import java.util.List;
import java.util.Set;

import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 초안의 거래처 또는 품목을 변경하며 생략한 값은 기존대로 둔다. */
public record PurchaseEdit(String supplierId, List<PurchaseCreate.Item> items) {
    private static final Set<String> FIELDS = Set.of("supplierId", "items");

    public static PurchaseEdit from(JsonNode json) {
        if (json == null || !json.isObject() || !FIELDS.containsAll(json.propertyNames())) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "초안 수정 항목을 확인해 주세요.");
        }
        return new PurchaseEdit(json.has("supplierId") ? PurchaseCreate.supplier(json) : null,
                json.has("items") ? PurchaseCreate.parseItems(json.get("items")) : null);
    }
}
