package com.soloerp.pos.sales.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@ConditionalOnProperty(name = "pos.sales.retry-enabled", havingValue = "true", matchIfMissing = true)
class PosSaleRetryScheduler {
    private final PosSaleDispatch dispatch;
    private final PosReturns returns;

    PosSaleRetryScheduler(PosSaleDispatch dispatch, PosReturns returns) {
        this.dispatch = dispatch;
        this.returns = returns;
    }

    // DB에 기록된 시각이 지난 이벤트만 처리해 서버 재시작 뒤에도 재시도 순서를 유지한다.
    @Scheduled(fixedDelay = 1000)
    void retry() {
        dispatch.sendDue();
    }

    @Scheduled(fixedDelay = 5000)
    void checkInspections() {
        returns.refreshDueRefunds();
    }
}
