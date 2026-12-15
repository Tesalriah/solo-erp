package com.soloerp.erp.transfer.dto;

import java.util.List;

import com.soloerp.erp.transfer.dto.TransferCreate.Item;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 승인된 재고 이동에서 실제 출고한 SKU와 수량을 받는다. */
public record TransferDispatch(List<Item> items) {
    public static TransferDispatch from(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1 || !body.has("items")) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "출고 품목과 수량을 입력해 주세요.");
        }
        return new TransferDispatch(TransferCreate.parseItems(body.get("items")));
    }
}
