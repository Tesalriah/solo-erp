package com.soloerp.shop.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

import com.soloerp.shop.integration.ShopErpReservations;
import com.soloerp.shop.integration.ShopErpSales;
import com.soloerp.shop.integration.ShopErpReturns;
import com.soloerp.shop.order.repository.ShopOrderRepository;
import com.soloerp.shop.payment.repository.ShopFullRefunds;
import com.soloerp.shop.payment.repository.ShopPartialRefundRepository;
import com.soloerp.shop.returns.repository.ShopReturnRepository;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox.Type;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox.Work;
import com.soloerp.shop.payment.repository.ShopPaymentRepository;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ShopPaymentDispatch {
    private static final int[] RETRY_SECONDS = {5, 30, 120};
    private final ShopOrderRepository orders;
    private final ShopPaymentOutbox outbox;
    private final ShopPaymentRepository payments;
    private final ShopFullRefunds refunds;
    private final ShopErpSales erp;
    private final ShopErpReservations reservations;
    private final ShopErpReturns erpReturns;
    private final ShopPartialRefundRepository partialRefunds;
    private final ShopReturnRepository returns;
    private final TransactionTemplate transactions;

    ShopPaymentDispatch(ShopOrderRepository orders, ShopPaymentOutbox outbox, ShopPaymentRepository payments,
                        ShopFullRefunds refunds, ShopErpSales erp, ShopErpReservations reservations,
                        ShopErpReturns erpReturns, ShopPartialRefundRepository partialRefunds,
                        ShopReturnRepository returns, TransactionTemplate transactions) {
        this.orders = orders;
        this.outbox = outbox;
        this.payments = payments;
        this.refunds = refunds;
        this.erp = erp;
        this.reservations = reservations;
        this.erpReturns = erpReturns;
        this.partialRefunds = partialRefunds;
        this.returns = returns;
        this.transactions = transactions;
    }

    // ERP 호출 동안 Shop 트랜잭션을 유지하지 않는다. 결과 반영 때 주문과 처리권을 다시 대조한다.
    public void send(String key) {
        var claimed = Objects.requireNonNull(transactions.execute(status -> outbox.claim(key)));
        if (claimed.isEmpty()) {
            return;
        }
        Work work = claimed.get();
        try {
            switch (work.type()) {
                case SALE_CONFIRM -> confirm(work);
                case ORDER_CANCEL -> cancel(work);
                case EXPIRED_REFUND, CANCEL_REFUND -> refund(work);
                case RETURN_REFUND -> confirmPartialRefund(work);
            }
        } catch (ShopErpReservations.ReleaseFailure failure) {
            retry(work, failure.getMessage(), failure.retryable());
        } catch (ShopErpReturns.RefundFailure failure) {
            retry(work, failure.getMessage(), failure.retryable());
        } catch (ShopErpSales.Failure failure) {
            retry(work, failure.getMessage(), failure.retryable());
        } catch (RefundUnverified failure) {
            retry(work, "REFUND_RESULT_UNVERIFIED", failure.retryable);
        } catch (TransientDataAccessException | DataAccessResourceFailureException | RecoverableDataAccessException unavailable) {
            retry(work, "SHOP_DB_UNAVAILABLE", true);
        }
    }

    private void confirm(Work work) {
        long order = work.payload().order();
        try {
            var result = erp.confirm(work.key(), work.payload().confirmation(), work.recover());
            transactions.executeWithoutResult(status -> {
                orders.lockPaymentState(order);
                if (outbox.finish(work, "SUCCEEDED", null, null)) {
                    orders.confirmPayment(order, result.shippedAt());
                }
            });
        } catch (ShopErpSales.ExpiredReservation expired) {
            enqueueRefund(work);
        }
    }

    private void enqueueRefund(Work work) {
        long order = work.payload().order();
        String key = ShopPaymentOutbox.refundKey(work.payload().payment());
        var added = transactions.execute(status -> {
            orders.lockPaymentState(order);
            if (!outbox.finish(work, "SUCCEEDED", null, "RESERVATION_EXPIRED")) {
                return false;
            }
            orders.beginCancellation(order);
            outbox.add(key, Type.EXPIRED_REFUND, work.payload());
            return true;
        });
        if (Boolean.TRUE.equals(added)) {
            send(key);
        }
    }

    private void cancel(Work work) {
        long order = work.payload().order();
        long payment = work.payload().payment();
        var gate = transactions.execute(status -> {
            String state = orders.lockPaymentState(order);
            if ("SHIPPED".equals(state)) {
                outbox.finish(work, "SUCCEEDED", null, "SHIPMENT_WON");
                return false;
            }
            if ("CANCELLED".equals(state)
                    || (payment != 0 && outbox.status(ShopPaymentOutbox.refundKey(payment)).isPresent())) {
                // 만료 보상 작업이 환불을 담당하므로 고객 취소 요청에서 같은 결제를 다시 환불하지 않는다.
                outbox.finish(work, "SUCCEEDED", null, null);
                return false;
            }
            return "CANCEL_PENDING".equals(state);
        });
        if (!Boolean.TRUE.equals(gate)) {
            return;
        }
        if (work.dependency() != null && outbox.status(work.dependency()).filter("SUCCEEDED"::equals).isEmpty()) {
            retry(work, "PAYMENT_CONFIRMATION_UNVERIFIED", false);
            return;
        }
        var cancellation = work.payload().cancellation();
        boolean released = reservations.release(work.key(), cancellation.reservation(), cancellation.transaction(),
                cancellation.location());
        Instant shipped = released ? null : erp.shippedAt(cancellation.transaction(), cancellation.reservation(),
                cancellation.location());
        var refundKey = transactions.execute(status -> {
            orders.lockPaymentState(order);
            if (!outbox.finish(work, "SUCCEEDED", null, released ? null : "SHIPMENT_WON")) {
                return null;
            }
            if (!released) {
                orders.confirmPayment(order, shipped);
            } else if (payment == 0) {
                orders.finishCancellation(order);
            } else {
                String key = ShopPaymentOutbox.cancellationRefundKey(payment);
                orders.setPaymentIntegration(order, "PENDING");
                outbox.add(key, Type.CANCEL_REFUND, work.payload());
                return key;
            }
            return null;
        });
        if (refundKey != null) {
            send(refundKey);
        }
    }

    private void refund(Work work) {
        long order = work.payload().order();
        transactions.executeWithoutResult(status -> {
            String state = orders.lockPaymentState(order);
            if (!outbox.finish(work, "SUCCEEDED", null, null)) {
                return;
            }
            var payment = payments.get(order, work.payload().payment());
            if (!"CANCEL_PENDING".equals(state) || !"SUCCEEDED".equals(payment.view().status())) {
                throw new RefundUnverified(false);
            }
            String reason = work.type() == Type.EXPIRED_REFUND ? "RESERVATION_EXPIRED" : "ORDER_CANCELLED";
            var outcome = refunds.confirm(payment.id(), new BigDecimal(payment.view().amount()), work.key(), reason,
                    work.recover());
            switch (outcome) {
                case SUCCEEDED -> orders.finishCancellation(order);
                case RETRY -> throw new RefundUnverified(true);
                case MISMATCH -> throw new RefundUnverified(false);
            }
        });
    }

    private void confirmPartialRefund(Work work) {
        var refund = work.payload().returnRefund();
        String reference = erpReturns.confirmRefund(refund.erpReturn(), refund.submission(), work.recover());
        transactions.executeWithoutResult(status -> {
            orders.lockPaymentState(work.payload().order());
            if (outbox.finish(work, "SUCCEEDED", null, null)) {
                partialRefunds.complete(refund.id(), work.key(), reference);
                returns.finishRefund(refund.id(), refund.completedTotal());
            }
        });
    }

    private void retry(Work work, String code, boolean retryable) {
        Instant next = retryable && work.attempts() < RETRY_SECONDS.length
                ? Instant.now().plusSeconds(RETRY_SECONDS[work.attempts()]) : null;
        String state = next == null ? "REQUIRES_REVIEW" : "RETRY_PENDING";
        transactions.executeWithoutResult(status -> {
            orders.lockPaymentState(work.payload().order());
            if (outbox.finish(work, state, next, code)) {
                if (work.type() == Type.RETURN_REFUND) {
                    returns.refundIntegration(work.payload().returnRefund().id(), state);
                } else {
                    orders.setPaymentIntegration(work.payload().order(), state);
                }
            }
        });
    }

    public void sendDue() {
        for (String key : outbox.due()) {
            send(key);
        }
    }

    private static final class RefundUnverified extends RuntimeException {
        private final boolean retryable;

        RefundUnverified(boolean retryable) {
            this.retryable = retryable;
        }
    }
}