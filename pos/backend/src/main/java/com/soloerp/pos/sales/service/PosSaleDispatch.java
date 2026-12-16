package com.soloerp.pos.sales.service;

import java.util.Objects;

import com.soloerp.pos.integration.ErpSaleClient;
import com.soloerp.pos.sales.repository.PosSaleOutbox;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PosSaleDispatch {
    private static final int[] RETRY_SECONDS = {5, 30, 120};
    private final PosSaleOutbox outbox;
    private final ErpSaleClient erp;
    private final TransactionTemplate transactions;

    PosSaleDispatch(PosSaleOutbox outbox, ErpSaleClient erp, TransactionTemplate transactions) {
        this.outbox = outbox;
        this.erp = erp;
        this.transactions = transactions;
    }

    // POS 트랜잭션을 커밋한 다음 ERP를 호출하고, 확인 결과를 새 트랜잭션으로 기록한다.
    public void send(String key) {
        var claimed = Objects.requireNonNull(transactions.execute(status -> outbox.claim(key)));
        if (claimed.isEmpty()) {
            return;
        }
        var work = claimed.get();
        try {
            var confirmedAt = erp.sync(work.key(), work.payload().confirmation(), work.recover());
            transactions.executeWithoutResult(status -> outbox.succeed(work, confirmedAt));
        } catch (ErpSaleClient.Failure failure) {
            Integer delay = failure.retryable() && work.attempts() < RETRY_SECONDS.length
                    ? RETRY_SECONDS[work.attempts()] : null;
            transactions.executeWithoutResult(status -> outbox.fail(work, failure.getMessage(), delay));
        }
    }

    public void sendDue() {
        for (var key : outbox.due()) {
            send(key);
        }
    }
}
