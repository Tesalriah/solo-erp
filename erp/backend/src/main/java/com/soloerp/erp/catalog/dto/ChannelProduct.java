package com.soloerp.erp.catalog.dto;

import java.util.List;

/** 채널에 공개할 상품과 판매 가능한 옵션을 반환한다. 시즌은 생략할 수 있다. */
public record ChannelProduct(String productId, String name, String categoryId, String seasonId, List<Sku> skus) {
    /** SKU 식별자는 발급 코드이며 판매 기준가는 정수 원 단위 문자열이다. */
    public record Sku(String skuId, String barcode, String color, String size, String basePrice) {
    }
}
