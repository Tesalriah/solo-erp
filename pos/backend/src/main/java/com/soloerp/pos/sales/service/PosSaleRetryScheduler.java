package com.soloerp.pos.sales.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "pos.sales.retry-enabled", havingValue = "true", matchIfMissing = true)
class PosSaleRetryScheduler {
    private final PosSaleDispatch dispatch;

    PosSaleRetryScheduler(PosSaleDispatch dispatch) {
        this.dispatch = dispatch;
    }

    // DB에 기록된 시각이 지난 이벤트만 처리해 서버 재시작 뒤에도 재시도 순서를 유지한다.
    @Scheduled(fixedDelay = 1000)
    void retry() {
        dispatch.sendDue();
    }
}
