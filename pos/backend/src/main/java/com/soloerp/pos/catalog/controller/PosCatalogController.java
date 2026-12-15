package com.soloerp.pos.catalog.controller;

import com.soloerp.pos.auth.security.PosPrincipal;
import com.soloerp.pos.catalog.dto.PosCatalogResponse.ProductPage;
import com.soloerp.pos.catalog.dto.PosCatalogResponse.Stock;
import com.soloerp.pos.catalog.dto.PosCatalogSearch;
import com.soloerp.pos.catalog.service.PosCatalog;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PosCatalogController {
    private final PosCatalog catalog;

    PosCatalogController(PosCatalog catalog) {
        this.catalog = catalog;
    }

    // 매장 직원 세션이 확인되면 ERP의 판매 상품을 키워드 또는 바코드로 검색한다.
    @GetMapping(path = "/api/v1/products", produces = MediaType.APPLICATION_JSON_VALUE)
    ProductPage products(@RequestParam(required = false) String q, @RequestParam(required = false) String barcode,
                         @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        return catalog.products(PosCatalogSearch.from(q, barcode, page, size));
    }

    // 클라이언트가 보낸 장소 대신 현재 세션에 연결된 매장 재고를 조회한다.
    @GetMapping(path = "/api/v1/inventories/{skuId}", produces = MediaType.APPLICATION_JSON_VALUE)
    Stock stock(@AuthenticationPrincipal PosPrincipal staff, @PathVariable String skuId) {
        return catalog.stock(staff.scope(), skuId);
    }
}
