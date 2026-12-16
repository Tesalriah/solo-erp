package com.soloerp.shop.catalog.dto;

import com.soloerp.shop.web.ShopApiProblem;

/** ERP 공개 카탈로그의 검색어, 카테고리 공개 ID, 페이지를 전달한다. */
public record ProductSearch(String query, String category, int page, int size) {
    public static ProductSearch from(String q, String category, String page, String size) {
        if ((q != null && (q.isBlank() || q.codePointCount(0, q.length()) > 100))
                || (category != null && !isErpId(category))) {
            throw ShopApiProblem.INVALID_REQUEST.exception();
        }
        try {
            var offset = page == null ? 0 : Integer.parseInt(page);
            var limit = size == null ? 20 : Integer.parseInt(size);
            if (offset < 0 || limit < 1 || limit > 100) {
                throw ShopApiProblem.INVALID_REQUEST.exception();
            }
            return new ProductSearch(q, category, offset, limit);
        } catch (NumberFormatException invalid) {
            throw ShopApiProblem.INVALID_REQUEST.exception();
        }
    }

    public static boolean isErpId(String input) {
        if (!input.matches("[1-9][0-9]{0,18}")) {
            return false;
        }
        try {
            Long.parseLong(input);
            return true;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }
}
