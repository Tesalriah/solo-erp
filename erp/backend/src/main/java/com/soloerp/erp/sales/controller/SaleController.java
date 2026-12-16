package com.soloerp.erp.sales.controller;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.sales.dto.IntegratedSale;
import com.soloerp.erp.sales.dto.SaleConfirm;
import com.soloerp.erp.sales.service.ChannelSales;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;

import com.soloerp.erp.integrationops.service.ChannelAttempts;
import com.soloerp.erp.integrationops.service.ChannelAttempts.Operation;
import com.soloerp.erp.web.TraceIdFilter;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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
@RequestMapping(path = "/api/v1/sales", produces = MediaType.APPLICATION_JSON_VALUE)
public class SaleController {
    private final ChannelSales sales;
    private final ChannelAttempts attempts;

    SaleController(ChannelSales sales, ChannelAttempts attempts) {
        this.sales = sales;
        this.attempts = attempts;
    }

    // 채널 결제를 유효 예약에 연결하고, POS는 같은 트랜잭션에서 예약 수량을 소비한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCOPE_sales:write')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = SaleConfirm.class)))
    public IntegratedSale confirm(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                                  @RequestBody JsonNode body, @AuthenticationPrincipal Jwt client, HttpServletResponse response) {
        var input = SaleConfirm.from(body);
        String traceId = response.getHeader(TraceIdFilter.TRACE_HEADER);
        return attempts.track(client, Operation.SALE_CONFIRM, input.externalTransactionId(),
                traceId, () -> sales.confirm(client, key, input, traceId));
    }

    // 응답을 잃은 채널은 원거래 식별자로 ERP 판매 확정 결과를 복원할 수 있다.
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_sales:read')")
    public Page<IntegratedSale> list(@RequestParam(required = false) String externalTransactionId,
                                     @RequestParam(required = false) String sourceSystem,
                                     @RequestParam(required = false) String page,
                                     @RequestParam(required = false) String size,
                                     @AuthenticationPrincipal Jwt client) {
        return sales.list(client, sourceSystem, externalTransactionId, Search.from(null, page, size));
    }

    // 호출 채널의 허용 장소에 있는 판매만 공개 판매 코드로 조회한다.
    @GetMapping("/{saleId}")
    @PreAuthorize("hasAuthority('SCOPE_sales:read')")
    public IntegratedSale detail(@PathVariable String saleId, @AuthenticationPrincipal Jwt client) {
        return sales.detail(client, saleId);
    }
}
