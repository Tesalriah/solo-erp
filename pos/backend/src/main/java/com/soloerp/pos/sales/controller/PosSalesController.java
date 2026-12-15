package com.soloerp.pos.sales.controller;

import com.soloerp.pos.auth.security.PosPrincipal;
import com.soloerp.pos.sales.dto.PosSale;
import com.soloerp.pos.sales.dto.PosSaleSearch;
import com.soloerp.pos.sales.service.PosSales;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/sales", produces = MediaType.APPLICATION_JSON_VALUE)
public class PosSalesController {
    private final PosSales sales;

    PosSalesController(PosSales sales) {
        this.sales = sales;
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
