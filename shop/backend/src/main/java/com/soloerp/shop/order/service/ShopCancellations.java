package com.soloerp.shop.order.service;

import java.util.Objects;

import com.soloerp.shop.order.dto.ShopOrder;
import com.soloerp.shop.order.repository.ShopCancellationRepository;
import com.soloerp.shop.order.repository.ShopCancellationRepository.Request;
import com.soloerp.shop.order.repository.ShopOrderRepository;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox.Cancellation;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox.Payload;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox.Type;
import com.soloerp.shop.payment.repository.ShopPaymentRepository;
import com.soloerp.shop.payment.service.ShopPaymentDispatch;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ShopCancellations {
    private final ShopOrderRepository orders;
    private final ShopCancellationRepository requests;
    private final ShopPaymentRepository payments;
    private final ShopPaymentOutbox outbox;
    private final ShopPaymentDispatch dispatch;
    private final ShopOrders read;
    private final TransactionTemplate transactions;

    ShopCancellations(ShopOrderRepository orders, ShopCancellationRepository requests, ShopPaymentRepository payments,
                      ShopPaymentOutbox outbox, ShopPaymentDispatch dispatch, ShopOrders read,
                      TransactionTemplate transactions) {
        this.orders = orders;
        this.requests = requests;
        this.payments = payments;
        this.outbox = outbox;
        this.dispatch = dispatch;
        this.read = read;
        this.transactions = transactions;
    }

    public ShopOrder cancel(long member, String id, String key, String reason) {
        long order;
        try {
            order = Long.parseLong(id);
        } catch (NumberFormatException invalid) {
            throw ShopApiProblem.ORDER_NOT_FOUND.exception();
        }
        try {
            transactions.executeWithoutResult(status -> stage(member, order, key, reason));
        } catch (DuplicateKeyException collision) {
            throw ShopApiProblem.CANCELLATION_IDEMPOTENCY_CONFLICT.exception();
        }
        dispatch.send(ShopPaymentOutbox.cancellationKey(order));
        var result = read.get(member, id);
        if ("SHIPPED".equals(result.status())) {
            throw ShopApiProblem.CANCELLATION_AFTER_SHIPMENT.exception();
        }
        return result;
    }

    private void stage(long member, long orderId, String key, String reason) {
        var order = orders.lockForPayment(member, orderId);
        var keyed = requests.byKey(member, key);
        keyed.ifPresent(existing -> verify(existing, orderId, reason));
        var previous = requests.byOrder(orderId);
        previous.ifPresent(existing -> verify(existing, orderId, reason));
        if ("SHIPPED".equals(order.status())) {
            throw ShopApiProblem.CANCELLATION_AFTER_SHIPMENT.exception();
        }
        if (keyed.isEmpty()) {
            requests.bind(member, key, orderId, reason);
        }
        if (previous.isPresent() || "CANCEL_PENDING".equals(order.status()) || "CANCELLED".equals(order.status())) {
            return;
        }
        var payment = payments.inEffect(orderId);
        if (payment.size() > 1 || (!payment.isEmpty() && !"SUCCEEDED".equals(payment.getFirst().view().status()))
                || ("CONFIRMED".equals(order.status()) && payment.isEmpty())) {
            throw ShopApiProblem.CANCELLATION_PAYMENT_UNVERIFIED.exception();
        }
        long paymentId = payment.isEmpty() ? 0 : payment.getFirst().id();
        var cancellation = new Cancellation(order.transaction(), order.reservation(), order.warehouse());
        // 결제 요청과 동일한 주문 잠금 아래 취소 의도와 예약 해제 작업을 저장한다.
        orders.beginCancellation(orderId);
        String confirmation = ShopPaymentOutbox.confirmationKey(orderId);
        String dependency = outbox.status(confirmation).isPresent() ? confirmation : null;
        outbox.add(ShopPaymentOutbox.cancellationKey(orderId), Type.ORDER_CANCEL,
                new Payload(orderId, paymentId, null, cancellation), dependency);
    }

    private static void verify(Request request, long order, String reason) {
        if (request.order() != order || !Objects.equals(request.reason(), reason)) {
            throw ShopApiProblem.CANCELLATION_IDEMPOTENCY_CONFLICT.exception();
        }
    }
}
