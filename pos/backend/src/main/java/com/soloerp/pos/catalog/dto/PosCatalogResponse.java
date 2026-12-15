package com.soloerp.pos.catalog.dto;

import java.util.List;

/** POS가 ERP 채널의 공개 상품·재고 계약에서 사용하는 응답을 정의한다. */
public final class PosCatalogResponse {
    private PosCatalogResponse() {
    }

    public record ProductPage(List<Product> items, int page, int size, boolean hasNext) {
    }

    public record Product(String productId, String name, String categoryId, String seasonId, List<Sku> skus) {
    }

    /** 판매 금액은 원 단위 정수 문자열이다. */
    public record Sku(String skuId, String barcode, String color, String size, String basePrice) {
    }

    /** 현재 매장의 가용재고와 예약 가능 여부다. */
    public record Stock(String skuId, String locationId, int availableQuantity, boolean reservationAvailable) {
    }
}
