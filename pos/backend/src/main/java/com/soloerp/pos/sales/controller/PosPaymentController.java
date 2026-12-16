package com.soloerp.pos.sales.controller;

import com.soloerp.pos.auth.security.PosPrincipal;
import com.soloerp.pos.sales.dto.PosPayment;
import com.soloerp.pos.sales.dto.PosReceipt;
import com.soloerp.pos.sales.dto.PosSaleCreate;
import com.soloerp.pos.sales.service.PosPayments;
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
@RequestMapping(path = "/api/v1/sales/{saleId}", produces = MediaType.APPLICATION_JSON_VALUE)
public class PosPaymentController {
    private final PosPayments payments;

    PosPaymentController(PosPayments payments) {
        this.payments = payments;
    }

    // 매장 판매에 모의 결제를 기록하고 ERP 판매 확정을 시도한다.
    @PostMapping(path = "/payments", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    PosPayment pay(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String saleId,
                   @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody JsonNode body) {
        return payments.pay(staff.scope(), PosSales.identifier(saleId), PosSaleCreate.key(key), PosPayment.request(body));
    }

    // 호출자가 저장한 결제 참조로 기존 결제 결과를 찾는다.
    @GetMapping("/payments")
    PosPayment.Page list(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String saleId,
                         @RequestParam(required = false) String clientPaymentId, @RequestParam(required = false) String page,
                         @RequestParam(required = false) String size) {
        return payments.list(staff.scope().storeId(), PosSales.identifier(saleId), clientPaymentId, page, size);
    }

    // 현재 매장 판매의 결제 ID를 조회한다.
    @GetMapping("/payments/{paymentId}")
    PosPayment detail(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String saleId, @PathVariable String paymentId) {
        return payments.detail(staff.scope().storeId(), PosSales.identifier(saleId), PosSales.identifier(paymentId));
    }

    // ERP에서 판매 확정을 확인한 뒤 영수증을 반환한다.
    @GetMapping("/receipt")
    PosReceipt receipt(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String saleId) {
        return payments.receipt(staff.scope().storeId(), PosSales.identifier(saleId));
    }
}
