package com.soloerp.shop.payment.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "shop.payments.retry-enabled", havingValue = "true", matchIfMissing = true)
class ShopPaymentScheduler {
    private final ShopPaymentDispatch dispatch;

    ShopPaymentScheduler(ShopPaymentDispatch dispatch) {
        this.dispatch = dispatch;
    }

    // 재시도 시각이 지났거나 임대가 만료된 작업을 DB에서 다시 읽는다.
    @Scheduled(fixedDelay = 1000)
    void resume() {
        dispatch.sendDue();
    }
}