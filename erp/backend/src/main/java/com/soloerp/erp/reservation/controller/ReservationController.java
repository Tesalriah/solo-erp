package com.soloerp.erp.reservation.controller;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.reservation.dto.ReservationRequest;
import com.soloerp.erp.reservation.dto.ReservationResponse;
import com.soloerp.erp.reservation.service.ChannelReservations;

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
import org.springframework.web.bind.annotation.DeleteMapping;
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
@RequestMapping(path = "/api/v1/inventory-reservations", produces = MediaType.APPLICATION_JSON_VALUE)
public class ReservationController {
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private final ChannelReservations reservations;
    private final ChannelAttempts attempts;

    ReservationController(ChannelReservations reservations, ChannelAttempts attempts) {
        this.reservations = reservations;
        this.attempts = attempts;
    }

    // 같은 요청의 재전송은 이미 확보한 수량을 다시 변경하지 않는다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCOPE_reservations:write')")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = ReservationRequest.class)))
    public ReservationResponse create(@RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
                                      @RequestBody JsonNode body, @AuthenticationPrincipal Jwt client, HttpServletResponse response) {
        var input = ReservationRequest.from(body);
        return attempts.track(client, Operation.RESERVATION_CREATE, input.externalTransactionId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER), () -> reservations.create(client, key, input));
    }

    // 응답 유실 시 채널 원거래와 선택한 예약 요청 ID로 결과를 조회한다.
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_reservations:read')")
    public Page<ReservationResponse> list(@RequestParam(required = false) String externalTransactionId,
                                          @RequestParam(required = false) String reservationRequestId,
                                          @RequestParam(required = false) String page,
                                          @RequestParam(required = false) String size,
                                          @AuthenticationPrincipal Jwt client) {
        return reservations.list(client, externalTransactionId, reservationRequestId, Search.from(null, page, size));
    }

    // 예약 공개 코드와 서비스 채널·장소가 일치하는 결과를 조회한다.
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_reservations:read')")
    public ReservationResponse detail(@PathVariable String id, @AuthenticationPrincipal Jwt client) {
        return reservations.detail(client, id);
    }

    // 출고 전 예약 수량을 반환한다. 종료 상태에서는 수량을 변경하지 않는다.
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('SCOPE_reservations:write')")
    public void release(@PathVariable String id, @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
                        @AuthenticationPrincipal Jwt client) {
        reservations.release(client, id, key);
    }
}
