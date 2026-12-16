package com.soloerp.erp.returns.controller;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.returns.dto.IntegratedReturn;
import com.soloerp.erp.returns.dto.ReturnRequest;
import com.soloerp.erp.returns.service.ChannelReturns;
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
@RequestMapping(path = "/api/v1/returns", produces = MediaType.APPLICATION_JSON_VALUE)
public class ChannelReturnController {
    private final ChannelReturns returns;
    private final ChannelAttempts attempts;

    ChannelReturnController(ChannelReturns returns, ChannelAttempts attempts) {
        this.returns = returns;
        this.attempts = attempts;
    }

    // 반품 최초 접수는 검수와 분리하며 재고 수량을 변경하지 않는다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCOPE_returns:write')")
    public IntegratedReturn create(@AuthenticationPrincipal Jwt client,
                                   @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                   @RequestBody JsonNode body, HttpServletResponse response) {
        var input = ReturnRequest.from(body);
        return attempts.track(client, Operation.RETURN_CREATE, input.externalTransactionId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER), () -> returns.create(client, key, input));
    }

    // 호출 채널의 반품 키로 이미 접수된 거래를 복원한다.
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_returns:read')")
    public Page<IntegratedReturn> list(@AuthenticationPrincipal Jwt client,
                                      @RequestParam(required = false) String externalReturnId,
                                      @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        return returns.list(client, externalReturnId, Search.from(null, page, size));
    }

    // 서비스 토큰에 허용된 원판매 장소의 반품 상세만 조회한다.
    @GetMapping("/{returnId}")
    @PreAuthorize("hasAuthority('SCOPE_returns:read')")
    public IntegratedReturn detail(@AuthenticationPrincipal Jwt client, @PathVariable String returnId) {
        return returns.detail(client, returnId);
    }
}
