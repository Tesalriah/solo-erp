package com.soloerp.pos.sales.dto;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

import com.soloerp.pos.web.PosApiProblem;

/** 판매 생성 시각의 양 끝을 포함하는 기간 조건과 매장 내 검색 조건이다. */
public record PosSaleSearch(String clientSaleId, PosSale.Status status, PosSale.IntegrationStatus integrationStatus,
                            Instant from, Instant to, int page, int size) {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public PosSaleSearch {
        if ((clientSaleId != null && !IDENTIFIER.matcher(clientSaleId).matches())
                || (from != null && to != null && from.isAfter(to)) || page < 0 || size < 1 || size > 100) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
    }

    public static PosSaleSearch from(String clientSaleId, String status, String integrationStatus, String from,
                                     String to, String page, String size) {
        try {
            return new PosSaleSearch(clientSaleId, status == null ? null : PosSale.Status.valueOf(status),
                    integrationStatus == null ? null : PosSale.IntegrationStatus.valueOf(integrationStatus),
                    time(from), time(to), page == null ? 0 : Integer.parseInt(page), size == null ? 20 : Integer.parseInt(size));
        } catch (IllegalArgumentException | DateTimeParseException invalid) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
    }

    public long offset() {
        return (long) page * size;
    }

    private static Instant time(String input) {
        return input == null ? null : OffsetDateTime.parse(input).toInstant();
    }
}
