package com.soloerp.erp.inventory.controller;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.inventory.dto.ChannelStock;
import com.soloerp.erp.inventory.service.ChannelInventory;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ChannelInventoryController {
    private final ChannelInventory inventory;

    ChannelInventoryController(ChannelInventory inventory) {
        this.inventory = inventory;
    }

    // 토큰에 허용된 장소의 채널용 가용재고를 조회한다.
    @GetMapping(path = "/api/v1/inventories", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_inventory:read')")
    public Page<ChannelStock> list(@RequestParam(required = false) String locationId,
                                  @RequestParam(required = false) String skuId,
                                  @RequestParam(required = false) String page,
                                  @RequestParam(required = false) String size,
                                  @AuthenticationPrincipal Jwt client) {
        if (locationId == null) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "locationId를 입력해 주세요.");
        }
        return inventory.list(client, locationId, skuId, Search.from(null, page, size));
    }
}
