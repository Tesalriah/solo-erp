package com.soloerp.erp.audit.dto;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.web.ApiProblem;
import org.springframework.http.HttpStatus;

/** 식별자 검색 조건과 UTC 기준 조회 기간을 검증한다. */
public record AuditQuery(String actorId, String operation, String targetId, String traceId, LocalDateTime from,
                         LocalDateTime to, Search pagination) {
    public static AuditQuery from(String actor, String operation, String target, String trace, String start,
                                  String end, String page, String size) {
        LocalDateTime first = date(start);
        LocalDateTime last = date(end);
        if (first != null && last != null && first.isAfter(last)) {
            throw invalidDate();
        }
        return new AuditQuery(CatalogInput.code(actor, "actorId"), CatalogInput.code(operation, "operation"),
                CatalogInput.code(target, "targetId"), CatalogInput.code(trace, "traceId"),
                first, last, Search.from(null, page, size));
    }

    private static LocalDateTime date(String value) {
        if (value == null) {
            return null;
        }
        try {
            var utc = OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
            if (utc.getYear() >= 1000 && utc.getYear() <= 9999) {
                return utc;
            }
        } catch (DateTimeParseException invalid) {
            throw invalidDate();
        }
        throw invalidDate();
    }

    private static ApiProblem invalidDate() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "감사 로그 조회 기간을 확인해 주세요.");
    }
}
