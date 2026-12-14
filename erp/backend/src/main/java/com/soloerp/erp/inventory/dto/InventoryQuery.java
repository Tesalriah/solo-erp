package com.soloerp.erp.inventory.dto;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;

/** 장소·SKU 공개 코드와 페이지 경계를 검증한다. */
public record InventoryQuery(String locationId, String skuId, boolean lowStockOnly, Search page) {
    public static InventoryQuery from(String locationId, String skuId, String lowStockOnly, String page, String size) {
        if (lowStockOnly != null && !lowStockOnly.equals("true") && !lowStockOnly.equals("false")) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "lowStockOnly 필드의 값을 확인해 주세요.");
        }
        return new InventoryQuery(CatalogInput.code(locationId, "locationId"), CatalogInput.code(skuId, "skuId"),
                "true".equals(lowStockOnly), Search.from(null, page, size));
    }
}
