package com.soloerp.pos.catalog.dto;

import com.soloerp.pos.web.PosApiProblem;

/** POS 상품 검색은 키워드·바코드 필터와 0부터 시작하는 페이지를 사용한다. */
public record PosCatalogSearch(String q, String barcode, int page, int size) {
    public PosCatalogSearch {
        validateTerm(q, 100);
        validateTerm(barcode, 64);
        if (page < 0 || size < 1 || size > 100) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
    }

    public static PosCatalogSearch from(String q, String barcode, String page, String size) {
        try {
            return new PosCatalogSearch(q, barcode, page == null ? 0 : Integer.parseInt(page),
                    size == null ? 20 : Integer.parseInt(size));
        } catch (NumberFormatException error) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
    }

    private static void validateTerm(String term, int max) {
        if (term != null && (term.isBlank() || term.codePointCount(0, term.length()) > max)) {
            throw PosApiProblem.INVALID_REQUEST.exception();
        }
    }
}
