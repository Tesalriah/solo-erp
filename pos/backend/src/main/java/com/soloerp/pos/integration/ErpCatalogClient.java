package com.soloerp.pos.integration;

import java.util.LinkedHashMap;
import java.util.List;

import com.soloerp.pos.catalog.dto.PosCatalogResponse.ProductPage;
import com.soloerp.pos.catalog.dto.PosCatalogResponse.Stock;
import com.soloerp.pos.catalog.dto.PosCatalogSearch;

import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

@Component
public class ErpCatalogClient {
    private final ErpClient erp;

    ErpCatalogClient(ErpClient erp) {
        this.erp = erp;
    }

    // URI 템플릿 값으로 검색어를 인코딩해 기호가 다른 쿼리 파라미터로 해석되지 않게 한다.
    public ProductPage products(PosCatalogSearch search) {
        return erp.get(ErpClient.CATALOG_READ, uri -> {
            uri.path("/api/v1/products").queryParam("page", search.page()).queryParam("size", search.size());
            var values = new LinkedHashMap<String, String>();
            if (search.q() != null) {
                uri.queryParam("q", "{q}");
                values.put("q", search.q());
            }
            if (search.barcode() != null) {
                uri.queryParam("barcode", "{barcode}");
                values.put("barcode", search.barcode());
            }
            return uri.build(values);
        }, ProductPage.class);
    }

    // ERP에 전달하는 장소는 서버가 검증한 POS 매장 매핑에서만 가져온다.
    public List<Stock> stock(String locationId, String skuId) {
        var page = erp.get(ErpClient.INVENTORY_READ, uri -> uri.path("/api/v1/inventories")
                .queryParam("locationId", "{location}").queryParam("skuId", "{sku}").queryParam("size", 2)
                .build(locationId, skuId), StockPage.class);
        if (page == null || page.items() == null || page.items().size() > 1 || page.items().contains(null) || page.hasNext()) {
            throw new RestClientException("ERP SKU 가용재고 응답이 올바르지 않습니다.");
        }
        return page.items();
    }

    private record StockPage(List<Stock> items, boolean hasNext) {
    }
}
