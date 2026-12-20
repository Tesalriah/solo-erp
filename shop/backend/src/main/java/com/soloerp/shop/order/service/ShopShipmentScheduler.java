package com.soloerp.shop.order.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "shop.shipments.sync-enabled", havingValue = "true", matchIfMissing = true)
class ShopShipmentScheduler {
    private final ShopShipmentRefresh shipments;

    ShopShipmentScheduler(ShopShipmentRefresh shipments) {
        this.shipments = shipments;
    }

    // 현재 주문에 저장된 다음 조회 시각부터 이어서 처리하므로 재기동 후에도 확정 주문을 놓치지 않는다.
    @Scheduled(fixedDelay = 5000)
    void sync() {
        shipments.refreshDue();
    }
}
