package com.soloerp.pos.sales.service;

import java.util.Objects;

import com.soloerp.pos.integration.ErpSaleClient;
import com.soloerp.pos.integration.ErpReturnClient;
import com.soloerp.pos.sales.repository.PosPartialRefundRepository;
import com.soloerp.pos.sales.repository.PosReturnRepository;
import com.soloerp.pos.sales.repository.PosSaleRepository;
import com.soloerp.pos.sales.repository.PosSaleOutbox.Work;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import com.soloerp.pos.sales.repository.PosSaleOutbox;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PosSaleDispatch {
    private static final int[] RETRY_SECONDS = {5, 30, 120};
    private final PosSaleOutbox outbox;
    private final ErpSaleClient erp;
    private final ErpReturnClient erpReturns;
    private final PosPartialRefundRepository refunds;
    private final PosReturnRepository returns;
    private final PosSaleRepository sales;
    private final TransactionTemplate transactions;

    PosSaleDispatch(PosSaleOutbox outbox, ErpSaleClient erp, ErpReturnClient erpReturns,
                    PosPartialRefundRepository refunds, PosReturnRepository returns,
                    PosSaleRepository sales, TransactionTemplate transactions) {
        this.outbox = outbox;
        this.erp = erp;
        this.erpReturns = erpReturns;
        this.refunds = refunds;
        this.returns = returns;
        this.sales = sales;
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
            if (work.payload().refund() == null) {
                var confirmedAt = erp.sync(work.key(), work.payload().confirmation(), work.recover());
                transactions.executeWithoutResult(status -> outbox.succeed(work, confirmedAt));
            } else {
                confirmRefund(work);
            }
        } catch (ErpSaleClient.Failure failure) {
            retry(work, failure.getMessage(), failure.retryable());
        } catch (ErpReturnClient.RefundFailure failure) {
            retry(work, failure.getMessage(), failure.retryable());
        } catch (TransientDataAccessException | DataAccessResourceFailureException unavailable) {
            retry(work, "POS_DB_UNAVAILABLE", true);
        }
    }

    private void confirmRefund(Work work) {
        var refund = work.payload().refund();
        String erpReference = erpReturns.confirmRefund(refund.erpReturn(), refund.submission(), work.recover());
        transactions.executeWithoutResult(status -> {
            sales.lockForWrite(refund.storeId(), work.payload().saleId());
            if (outbox.succeedRefund(work)) {
                refunds.complete(refund.id(), work.key(), erpReference);
                returns.finishRefund(refund.id(), refund.completedTotal());
            }
        });
    }

    private void retry(Work work, String code, boolean retryable) {
        Integer delay = retryable && work.attempts() < RETRY_SECONDS.length ? RETRY_SECONDS[work.attempts()] : null;
        transactions.executeWithoutResult(status -> outbox.fail(work, code, delay));
    }

    public void sendDue() {
        for (var key : outbox.due()) {
            send(key);
        }
    }
}
