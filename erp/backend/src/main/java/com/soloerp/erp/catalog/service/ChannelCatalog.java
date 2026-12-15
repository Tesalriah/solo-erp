package com.soloerp.erp.catalog.service;

import java.util.List;
import java.util.stream.Collectors;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.catalog.dto.ChannelProduct;
import com.soloerp.erp.catalog.entity.Product;
import com.soloerp.erp.catalog.entity.ProductSku;
import com.soloerp.erp.catalog.repository.CatalogRepository;
import com.soloerp.erp.integrationauth.security.ChannelAccess;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ChannelCatalog {
    private final CatalogRepository catalog;

    ChannelCatalog(CatalogRepository catalog) {
        this.catalog = catalog;
    }

    public Page<ChannelProduct> list(Jwt client, Search search, String categoryId, String barcode) {
        ChannelAccess.requireSalesChannel(client);
        Long category = categoryId == null ? null : CatalogInput.id(categoryId, "categoryId");
        if (barcode != null && (barcode.isBlank() || barcode.codePointCount(0, barcode.length()) > 64)) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "barcode를 확인해 주세요.");
        }
        var matches = catalog.channelProducts(search, category, barcode);
        var products = matches.stream().limit(search.size()).toList();
        var skus = catalog.skus(products.stream().map(Product::id).toList()).stream()
                .filter(ProductSku::active).collect(Collectors.groupingBy(ProductSku::productId));
        return new Page<>(products.stream().map(product -> response(product, skus.get(product.id()))).toList(),
                search.page(), search.size(), matches.size() > search.size());
    }

    public ChannelProduct detail(Jwt client, String productId) {
        ChannelAccess.requireSalesChannel(client);
        var product = catalog.product(CatalogInput.id(productId, "productId"), false);
        if (product == null || !product.active()) {
            throw missingProduct();
        }
        var skus = catalog.skus(List.of(product.id())).stream().filter(ProductSku::active).toList();
        if (skus.isEmpty()) {
            throw missingProduct();
        }
        return response(product, skus);
    }

    // 판매 채널의 응답에 매입 원가와 내부 상태는 포함하지 않는다.
    private static ChannelProduct response(Product product, List<ProductSku> skus) {
        var variants = skus.stream().map(sku -> new ChannelProduct.Sku(sku.skuCode(), sku.barcode(),
                sku.color(), sku.size(), sku.basePrice().toPlainString())).toList();
        return new ChannelProduct(product.id().toString(), product.name(), product.categoryId().toString(),
                product.seasonId() == null ? null : product.seasonId().toString(), variants);
    }

    private static ApiProblem missingProduct() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "판매 가능한 상품을 찾을 수 없습니다.");
    }
}
