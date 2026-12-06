package com.soloerp.erp.catalog.dto;

import java.util.List;

/** ERP 직원용 공개 식별자와 목록 응답을 정의한다. */
public final class CatalogResponse {
    private CatalogResponse() {
    }

    /** 기준정보 목록은 전체 건수 대신 다음 페이지의 존재 여부를 반환한다. */
    public record Page<T>(List<T> items, int page, int size, boolean hasNext) {
    }

    /** 카테고리와 시즌에서 상품 연결에 사용할 공개 ID다. */
    public record RefCode(String id, String code, String name, boolean active) {
    }

    /** 하나의 상품에 속한 SKU를 함께 반환한다. 시즌이 없으면 seasonId는 null이다. */
    public record StaffProduct(String productId, String name, String categoryId, String seasonId, boolean active,
                               List<StaffSku> skus) {
    }

    /** SKU ID는 발급된 코드이며 원 단위 금액은 정밀도를 유지하도록 문자열로 반환한다. */
    public record StaffSku(String skuId, String barcode, String color, String size, String purchaseCost,
                           String basePrice, boolean active) {
    }
}
