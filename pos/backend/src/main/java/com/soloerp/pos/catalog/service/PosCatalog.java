package com.soloerp.pos.catalog.service;

import java.util.regex.Pattern;

import com.soloerp.pos.auth.repository.PosAccountRepository.StoreScope;
import com.soloerp.pos.catalog.dto.PosCatalogResponse.ProductPage;
import com.soloerp.pos.catalog.dto.PosCatalogResponse.Stock;
import com.soloerp.pos.catalog.dto.PosCatalogSearch;
import com.soloerp.pos.integration.ErpCatalogClient;
import com.soloerp.pos.web.PosApiProblem;

import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

@Service
public class PosCatalog {
    private static final Pattern SKU = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private final ErpCatalogClient erp;

    PosCatalog(ErpCatalogClient erp) {
        this.erp = erp;
    }

    public ProductPage products(PosCatalogSearch search) {
        ProductPage page;
        try {
            page = erp.products(search);
        } catch (RestClientException unavailable) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
        if (page == null || page.items() == null) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
        return page;
    }

    public Stock stock(StoreScope store, String skuId) {
        if (!SKU.matcher(skuId).matches()) {
            throw PosApiProblem.STOCK_NOT_FOUND.exception();
        }
        Stock stock;
        try {
            stock = erp.stock(store.erpLocationCode(), skuId).stream().findFirst()
                    .orElseThrow(PosApiProblem.STOCK_NOT_FOUND::exception);
        } catch (RestClientException unavailable) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
        // ERP 응답이 요청 매장·SKU와 일치할 때만 POS에 전달한다.
        if (!store.erpLocationCode().equalsIgnoreCase(stock.locationId()) || !skuId.equalsIgnoreCase(stock.skuId())
                || stock.availableQuantity() < 0) {
            throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
        return stock;
    }
}
