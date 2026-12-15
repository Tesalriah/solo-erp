package com.soloerp.pos.sales.controller;

import com.soloerp.pos.auth.security.PosPrincipal;
import com.soloerp.pos.sales.dto.PosSale;
import com.soloerp.pos.sales.dto.PosSaleCreate;
import com.soloerp.pos.sales.dto.PosSaleSearch;
import com.soloerp.pos.sales.service.PosSaleCreation;
import com.soloerp.pos.sales.service.PosSales;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(path = "/api/v1/sales", produces = MediaType.APPLICATION_JSON_VALUE)
public class PosSalesController {
    private final PosSales sales;
    private final PosSaleCreation creation;

    PosSalesController(PosSales sales, PosSaleCreation creation) {
        this.creation = creation;
        this.sales = sales;
    }

    // POS 매장의 판매를 저장하고 ERP 예약이 확인된 건만 결제 대기 응답으로 반환한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    PosSale create(@AuthenticationPrincipal PosPrincipal staff,
                   @RequestHeader(name = "Idempotency-Key", required = false) String key,
                   @RequestBody JsonNode body) {
        return creation.create(staff.scope(), PosSaleCreate.key(key), PosSaleCreate.from(body));
    }

    // 로그인 매장의 판매를 거래 키·상태·생성 시각 조건으로 조회한다.
    @GetMapping
    PosSale.Page list(@AuthenticationPrincipal PosPrincipal staff, @RequestParam(required = false) String clientSaleId,
                      @RequestParam(required = false) String status, @RequestParam(required = false) String from,
                      @RequestParam(required = false) String to, @RequestParam(required = false) String page,
                      @RequestParam(required = false) String size) {
        return sales.list(staff.scope().storeId(), PosSaleSearch.from(clientSaleId, status, from, to, page, size));
    }

    // POS 세션 매장에 저장된 판매 한 건과 품목의 금액 스냅샷을 반환한다.
    @GetMapping("/{saleId}")
    PosSale detail(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String saleId) {
        return sales.detail(staff.scope().storeId(), saleId);
    }
}
