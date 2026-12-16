package com.soloerp.shop.catalog.dto;

import java.util.List;

/** 온라인 스토어에서 공개하는 상품과 SKU 가격 정보다. */
public record ChannelProduct(String productId, String name, String categoryId, String seasonId, List<Sku> skus) {
    public record Sku(String skuId, String barcode, String color, String size, String basePrice) {
    }

    public record Page(List<ChannelProduct> items, int page, int size, boolean hasNext) {
    }
}
