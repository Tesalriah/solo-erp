package com.soloerp.erp.inventory.service;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.integrationauth.security.ChannelAccess;
import com.soloerp.erp.inventory.dto.ChannelStock;
import com.soloerp.erp.inventory.repository.ChannelInventoryRepository;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

@Service
public class ChannelInventory {
    private final ChannelInventoryRepository inventory;

    ChannelInventory(ChannelInventoryRepository inventory) {
        this.inventory = inventory;
    }

    public Page<ChannelStock> list(Jwt client, String locationId, String skuId, Search page) {
        String location = ChannelAccess.requireLocation(client, CatalogInput.code(locationId, "locationId"));
        var rows = inventory.list(location, CatalogInput.code(skuId, "skuId"), page);
        return new Page<>(rows.stream().limit(page.size()).toList(), page.page(), page.size(), rows.size() > page.size());
    }
}
