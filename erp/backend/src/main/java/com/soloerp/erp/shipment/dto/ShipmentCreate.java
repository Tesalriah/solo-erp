package com.soloerp.erp.shipment.dto;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 출고 범위는 예약에 저장된 품목 전체로 정한다. */
public record ShipmentCreate(String reservationId) {
    public static ShipmentCreate from(JsonNode json) {
        if (json == null || !json.isObject() || json.size() != 1 || !json.path("reservationId").isString()) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "reservationId를 입력해 주세요.");
        }
        return new ShipmentCreate(CatalogInput.code(json.get("reservationId").stringValue(), "reservationId"));
    }
}
