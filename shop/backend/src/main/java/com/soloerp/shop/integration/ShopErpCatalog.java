package com.soloerp.shop.integration;

import java.net.URI;
import java.util.HashMap;
import java.util.Optional;
import java.util.function.Function;

import com.soloerp.shop.catalog.dto.ChannelProduct;
import com.soloerp.shop.catalog.dto.ProductSearch;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriBuilder;

@Component
public class ShopErpCatalog {
    private static final String SCOPE = "catalog:read";
    private static final String PRODUCTS = "/api/v1/products";
    private final ShopErpClient erp;

    ShopErpCatalog(ShopErpClient erp) {
        this.erp = erp;
    }

    public ChannelProduct.Page list(ProductSearch search) {
        var page = request(uri -> {
            var builder = uri.path(PRODUCTS).queryParam("page", search.page()).queryParam("size", search.size());
            var fields = new HashMap<String, String>();
            if (search.query() != null) {
                builder.queryParam("q", "{q}");
                fields.put("q", search.query());
            }
            if (search.category() != null) {
                builder.queryParam("categoryId", "{categoryId}");
                fields.put("categoryId", search.category());
            }
            return builder.build(fields);
        }, ChannelProduct.Page.class, false);
        if (page.items() == null || page.items().size() > search.size()
                || page.size() != search.size() || page.page() != search.page()) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        return page;
    }

    public ChannelProduct detail(String productId) {
        var product = request(uri -> uri.path(PRODUCTS).pathSegment("{id}").build(productId), ChannelProduct.class, true);
        if (!productId.equals(product.productId()) || product.skus() == null || product.skus().isEmpty()) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        return product;
    }

    // ERP 검색 결과는 부분 일치로 반환되므로 실제 장바구니 SKU는 정확히 일치하는 항목만 사용한다.
    public Optional<Offer> findSku(String sku) {
        int page = 0;
        ChannelProduct.Page result;
        do {
            result = list(new ProductSearch(sku, null, page++, 100));
            for (var product : result.items()) {
                if (product == null || product.skus() == null || product.name() == null) {
                    throw ShopApiProblem.ERP_UNAVAILABLE.exception();
                }
                for (var item : product.skus()) {
                    if (item != null && sku.equalsIgnoreCase(item.skuId())) {
                        if (item.basePrice() == null || !item.basePrice().matches("0|[1-9][0-9]{0,14}")
                                || product.name().isBlank() || product.name().codePointCount(0, product.name().length()) > 160) {
                            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
                        }
                        return Optional.of(new Offer(product.name(), item.basePrice()));
                    }
                }
            }
        } while (result.hasNext());
        return Optional.empty();
    }

    private <T> T request(Function<UriBuilder, URI> uri, Class<T> type, boolean detail) {
        try {
            return erp.request(SCOPE, http -> http.get().uri(uri), type);
        } catch (RestClientResponseException unavailable) {
            if (detail && HttpStatus.NOT_FOUND.equals(unavailable.getStatusCode())) {
                throw ShopApiProblem.PRODUCT_NOT_FOUND.exception();
            }
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        } catch (RestClientException unavailable) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    /** 판매 가능한 SKU의 ERP 표준 표시명과 단가다. */
    public record Offer(String productName, String unitPrice) {
    }
}