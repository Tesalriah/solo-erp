package com.soloerp.pos.sales.controller;

import java.util.List;

import com.soloerp.pos.auth.security.PosPrincipal;
import com.soloerp.pos.sales.dto.PosSale;
import com.soloerp.pos.sales.dto.PosSaleCreate;
import com.soloerp.pos.sales.dto.PosSaleSearch;
import com.soloerp.pos.sales.service.PosSaleCreation;
import com.soloerp.pos.sales.service.PosSaleCancellation;
import com.soloerp.pos.web.PosApiProblem;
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

    private final PosSaleCancellation cancellation;

    PosSalesController(PosSales sales, PosSaleCreation creation, PosSaleCancellation cancellation) {
        this.cancellation = cancellation;
        this.creation = creation;
        this.sales = sales;
    }

    // 판매 생성에서 선택할 수 있는 현재 매장의 활성 단말 코드다.
    @GetMapping("/terminals")
    List<String> terminals(@AuthenticationPrincipal PosPrincipal staff) {
        return creation.activeTerminals(staff.scope());
    }

    // POS 매장의 판매를 저장하고 ERP 예약이 확인된 건만 결제 대기 응답으로 반환한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    PosSale create(@AuthenticationPrincipal PosPrincipal staff,
                   @RequestHeader(name = "Idempotency-Key", required = false) String key,
                   @RequestBody JsonNode body) {
        return creation.create(staff.scope(), PosSaleCreate.key(key), PosSaleCreate.from(body));
    }

    // 결제 대기 판매를 취소하고 ERP 예약이 반환된 결과를 조회한다.
    @PostMapping(path = "/{saleId}/cancellations", consumes = MediaType.APPLICATION_JSON_VALUE)
    PosSale cancel(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String saleId,
                   @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody JsonNode body) {
        if (!body.isObject() || body.size() > 1 || (!body.isEmpty() && !body.path("reason").isString())) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
        String reason = body.isEmpty() ? null : body.path("reason").asString();
        if (reason != null && (reason.isEmpty() || reason.codePointCount(0, reason.length()) > 512)) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
        return cancellation.cancel(staff.scope(), PosSales.identifier(saleId), PosSaleCreate.key(key), reason);
    }

    // 로그인 매장의 판매를 거래 키·업무 및 연동 상태·생성 시각 조건으로 조회한다.
    @GetMapping
    PosSale.Page list(@AuthenticationPrincipal PosPrincipal staff, @RequestParam(required = false) String clientSaleId,
                      @RequestParam(required = false) String status, @RequestParam(required = false) String integrationStatus,
                      @RequestParam(required = false) String from, @RequestParam(required = false) String to,
                      @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        return sales.list(staff.scope().storeId(), PosSaleSearch.from(clientSaleId, status, integrationStatus, from, to, page, size));
    }

    // POS 세션 매장에 저장된 판매 한 건과 품목의 금액 스냅샷을 반환한다.
    @GetMapping("/{saleId}")
    PosSale detail(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String saleId) {
        return sales.detail(staff.scope().storeId(), saleId);
    }
}
