package com.soloerp.erp.returns.controller;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.returns.dto.IntegratedRefund;
import com.soloerp.erp.returns.dto.RefundConfirmation;
import com.soloerp.erp.returns.service.ChannelRefunds;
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
@RequestMapping(path = "/api/v1/returns/{returnId}/refund-confirmations", produces = MediaType.APPLICATION_JSON_VALUE)
public class ChannelRefundController {
    private final ChannelRefunds refunds;

    ChannelRefundController(ChannelRefunds refunds) {
        this.refunds = refunds;
    }

    // 채널이 완료한 환불을 같은 원판매 품목의 결제액 범위에서 확정한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCOPE_returns:write')")
    public IntegratedRefund confirm(@AuthenticationPrincipal Jwt client, @PathVariable String returnId,
                                   @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                   @RequestBody JsonNode body, HttpServletResponse response) {
        return refunds.confirm(client, returnId, key, RefundConfirmation.from(body),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 같은 채널의 환불 참조로 완료 결과를 조회한다.
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_returns:read')")
    public Page<IntegratedRefund> list(@AuthenticationPrincipal Jwt client, @PathVariable String returnId,
                                      @RequestParam(required = false) String externalRefundId,
                                      @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        return refunds.list(client, returnId, externalRefundId, Search.from(null, page, size));
    }
}
