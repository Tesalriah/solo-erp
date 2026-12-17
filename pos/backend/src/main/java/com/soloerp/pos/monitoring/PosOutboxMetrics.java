package com.soloerp.pos.monitoring;

import java.util.Map;

import com.soloerp.pos.sales.repository.PosSaleOutbox;
import com.soloerp.pos.sales.repository.PosSaleOutbox.OpenState;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 지표 요청과 DB 조회를 분리하고 최신 판매 전송 대기 건수를 제공한다. */
@Component
@Profile("pos-metrics")
public class PosOutboxMetrics implements MeterBinder {
    private final PosSaleOutbox outbox;
    private volatile Map<OpenState, Long> snapshot;

    PosOutboxMetrics(PosSaleOutbox outbox) {
        this.outbox = outbox;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        for (var state : OpenState.values()) {
            Gauge.builder("soloerp.pos.outbox.events", this, metrics -> metrics.count(state))
                    .description("POS 판매 전송의 미완료 이벤트 수")
                    .tag("status", state.name())
                    .register(registry);
        }
    }

    // DB를 읽지 못하면 건수를 알 수 없으므로 0 대신 NaN을 노출한다.
    @Scheduled(fixedDelayString = "${pos.metrics.outbox-sample-delay-ms:5000}")
    public void refresh() {
        try {
            snapshot = Map.copyOf(outbox.openCounts());
        } catch (DataAccessException unavailable) {
            snapshot = null;
        }
    }

    private double count(OpenState state) {
        var counts = snapshot;
        return counts == null ? Double.NaN : counts.getOrDefault(state, 0L);
    }
}
