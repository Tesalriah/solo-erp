package com.soloerp.erp.integrationops.dto;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Set;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

/** 운영자가 조회할 거래·추적 ID, 시도 상태와 UTC 조회 경계를 지정한다. */
public record IntegrationQuery(String transaction, String trace, String status, LocalDateTime from, LocalDateTime to,
                               Search page) {
    private static final Set<String> STATUSES = Set.of("PENDING", "SUCCEEDED", "RETRY_PENDING", "REQUIRES_REVIEW");

    public static IntegrationQuery from(String transaction, String trace, String status, String start, String end,
                                        String page, String size) {
        LocalDateTime first = time(start);
        LocalDateTime last = time(end);
        if ((status != null && !STATUSES.contains(status)) || (first != null && last != null && first.isAfter(last))) {
            throw invalid();
        }
        return new IntegrationQuery(CatalogInput.code(transaction, "transactionId"), CatalogInput.code(trace, "traceId"),
                status, first, last, Search.from(null, page, size));
    }

    private static LocalDateTime time(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            var value = OffsetDateTime.parse(raw).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
            if (value.getYear() < 1000 || value.getYear() > 9999) {
                throw invalid();
            }
            return value;
        } catch (DateTimeParseException invalid) {
            throw invalid();
        }
    }

    private static ApiProblem invalid() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "연동 시도 조회 기간과 상태를 확인해 주세요.");
    }
}
