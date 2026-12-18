package com.soloerp.shop.integration;

import java.util.List;
import java.util.Locale;

import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

@Component
public class ShopErpInventory {
    private final ShopErpClient erp;
    private final String warehouse;

    ShopErpInventory(ShopErpClient erp, @Value("${shop.erp.warehouse-code}") String warehouse) {
        this.erp = erp;
        this.warehouse = warehouse.toUpperCase(Locale.ROOT);
    }

    public String warehouse() {
        if (!warehouse.matches("[A-Z0-9_-]{1,64}")) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
        return warehouse;
    }

    // 요청이 지정한 장소를 신뢰하지 않고 Shop 서비스에 설정된 물류센터에서만 가용량을 확인한다.
    public int reservableQuantity(String sku) {
        String location = warehouse();
        try {
            var page = erp.request("inventory:read", http -> http.get().uri(uri -> uri
                    .path("/api/v1/inventories").queryParam("locationId", location)
                    .queryParam("skuId", sku).queryParam("size", 2).build()), StockPage.class);
            if (page.items() == null || page.items().size() > 1 || page.hasNext()) {
                throw ShopApiProblem.ERP_UNAVAILABLE.exception();
            }
            if (page.items().isEmpty()) {
                return 0;
            }
            var item = page.items().getFirst();
            if (item == null || !sku.equalsIgnoreCase(item.skuId()) || !location.equalsIgnoreCase(item.locationId())
                    || item.availableQuantity() == null || item.availableQuantity() < 0 || item.reservationAvailable() == null) {
                throw ShopApiProblem.ERP_UNAVAILABLE.exception();
            }
            return item.reservationAvailable() ? item.availableQuantity() : 0;
        } catch (RestClientException unavailable) {
            throw ShopApiProblem.ERP_UNAVAILABLE.exception();
        }
    }

    private record StockPage(List<Stock> items, boolean hasNext) {
    }

    private record Stock(String skuId, String locationId, Integer availableQuantity, Boolean reservationAvailable) {
    }
}