package com.soloerp.pos.sales.controller;

import com.soloerp.pos.auth.security.PosPrincipal;
import com.soloerp.pos.sales.dto.PosReturn;
import com.soloerp.pos.sales.dto.PosSaleCreate;
import com.soloerp.pos.sales.service.PosReturns;
import com.soloerp.pos.sales.service.PosSales;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(path = "/api/v1/sales/{saleId}/returns", produces = MediaType.APPLICATION_JSON_VALUE)
public class PosReturnController {
    private final PosReturns returns;

    PosReturnController(PosReturns returns) {
        this.returns = returns;
    }

    // 현재 매장의 완료 판매를 기준으로 반품을 접수하고 ERP에 전달한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    PosReturn create(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String saleId,
                     @RequestHeader(name = "Idempotency-Key", required = false) String key,
                     @RequestBody JsonNode body) {
        return returns.create(staff.scope(), PosSales.identifier(saleId), PosSaleCreate.key(key), PosReturn.Request.from(body));
    }

    // 매장 반품 목록을 조회하고 업무 ID가 있는 경우 ERP 결과를 다시 확인한다.
    @GetMapping
    PosReturn.Page list(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String saleId,
                        @RequestParam(required = false) String clientReturnId,
                        @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        return returns.list(staff.scope(), PosSales.identifier(saleId), clientReturnId, page, size);
    }

    // 반품 상세의 검수·환불 상태를 ERP와 대조해 갱신한다.
    @GetMapping("/{returnId}")
    PosReturn detail(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String saleId, @PathVariable String returnId) {
        return returns.detail(staff.scope(), PosSales.identifier(saleId), PosSales.identifier(returnId));
    }
}
