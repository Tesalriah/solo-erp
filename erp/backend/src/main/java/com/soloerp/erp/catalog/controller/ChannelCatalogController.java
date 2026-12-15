package com.soloerp.erp.catalog.controller;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.catalog.dto.ChannelProduct;
import com.soloerp.erp.catalog.service.ChannelCatalog;

import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/products", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAuthority('SCOPE_catalog:read')")
public class ChannelCatalogController {
    private final ChannelCatalog catalog;

    ChannelCatalogController(ChannelCatalog catalog) {
        this.catalog = catalog;
    }

    // 채널 공용 상품을 검색하고 활성 옵션만 포함해 반환한다.
    @GetMapping
    public Page<ChannelProduct> list(@AuthenticationPrincipal Jwt client, @RequestParam(required = false) String q,
                                     @RequestParam(required = false) String page, @RequestParam(required = false) String size,
                                     @RequestParam(required = false) String categoryId,
                                     @RequestParam(required = false) String barcode) {
        return catalog.list(client, Search.from(q, page, size), categoryId, barcode);
    }

    // 판매 가능한 상품의 상세와 가격을 조회한다.
    @GetMapping("/{productId}")
    public ChannelProduct detail(@AuthenticationPrincipal Jwt client, @PathVariable String productId) {
        return catalog.detail(client, productId);
    }
}
