package com.soloerp.shop.catalog.controller;

import com.soloerp.shop.catalog.dto.ChannelProduct;
import com.soloerp.shop.catalog.dto.ProductSearch;
import com.soloerp.shop.integration.ShopErpCatalog;
import com.soloerp.shop.web.ShopApiProblem;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/products", produces = MediaType.APPLICATION_JSON_VALUE)
public class ProductsController {
    private final ShopErpCatalog catalog;

    ProductsController(ShopErpCatalog catalog) {
        this.catalog = catalog;
    }

    // 로그인 없이 ERP에서 판매 가능한 상품을 검색한다.
    @GetMapping
    ChannelProduct.Page list(@RequestParam(required = false) String q,
                            @RequestParam(required = false) String categoryId,
                            @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        return catalog.list(ProductSearch.from(q, categoryId, page, size));
    }

    // 고객에게 공개할 상품과 SKU를 조회하고 ERP에 없는 상품은 404로 반환한다.
    @GetMapping("/{productId}")
    ChannelProduct detail(@PathVariable String productId) {
        if (!ProductSearch.isErpId(productId)) {
            throw ShopApiProblem.PRODUCT_NOT_FOUND.exception();
        }
        return catalog.detail(productId);
    }
}
