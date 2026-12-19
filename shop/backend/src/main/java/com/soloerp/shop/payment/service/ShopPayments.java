package com.soloerp.shop.payment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import com.soloerp.shop.integration.ShopErpSales.Confirmation;
import com.soloerp.shop.order.repository.ShopOrderRepository;
import com.soloerp.shop.order.repository.ShopOrderRepository.OrderLine;
import com.soloerp.shop.payment.dto.ShopPayment;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox.Payload;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox.Type;
import com.soloerp.shop.payment.repository.ShopPaymentRepository;
import com.soloerp.shop.payment.repository.ShopPaymentRepository.Payment;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ShopPayments {
    private final ShopOrderRepository orders;
    private final ShopPaymentRepository payments;
    private final ShopPaymentOutbox outbox;
    private final ShopPaymentDispatch dispatch;
    private final TransactionTemplate transactions;

    ShopPayments(ShopOrderRepository orders, ShopPaymentRepository payments, ShopPaymentOutbox outbox,
                 ShopPaymentDispatch dispatch, TransactionTemplate transactions) {
        this.orders = orders;
        this.payments = payments;
        this.outbox = outbox;
        this.dispatch = dispatch;
        this.transactions = transactions;
    }

    public ShopPayment pay(long member, long order, String key, String client) {
        Accepted result;
        try {
            result = Objects.requireNonNull(transactions.execute(status -> capture(member, order, key, client)));
        } catch (DuplicateKeyException collision) {
            throw ShopApiProblem.PAYMENT_IDEMPOTENCY_CONFLICT.exception();
        }
        if (result.created()) {
            dispatch.send(ShopPaymentOutbox.confirmationKey(order));
        }
        return result.view();
    }

    private Accepted capture(long member, long orderId, String key, String client) {
        var order = orders.lockForPayment(member, orderId);
        var keyed = payments.byKey(member, key);
        if (keyed.isPresent()) {
            return replay(keyed.get(), orderId, client);
        }
        var previous = payments.byClient(orderId, client);
        if (previous.isPresent()) {
            payments.bind(member, key, previous.get().id());
            return replay(previous.get(), orderId, client);
        }
        if (!"PENDING_PAYMENT".equals(order.status()) || payments.hasPaymentInEffect(orderId)) {
            throw ShopApiProblem.PAYMENT_STATE_CONFLICT.exception();
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (order.expiresAt() == null || !order.expiresAt().isAfter(now)) {
            throw ShopApiProblem.ORDER_RESERVATION_EXPIRED.exception();
        }
        var items = orders.lines(List.of(orderId)).stream().map(OrderLine::line).toList();
        if (items.isEmpty() || order.warehouse() == null) {
            throw ShopApiProblem.PAYMENT_STATE_CONFLICT.exception();
        }
        BigDecimal amount = items.stream().map(line -> new BigDecimal(line.paidAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
        // 모의 결제 결과와 동일 결제의 ERP 전송 이벤트를 같은 Shop 트랜잭션에서 저장한다.
        var payment = payments.capture(orderId, client, amount, now);
        payments.bind(member, key, payment.id());
        orders.recordCapturedPayment(orderId, now);
        var request = new Confirmation(order.transaction(), order.reservation(), order.warehouse(), payment.reference(), now, items);
        outbox.add(ShopPaymentOutbox.confirmationKey(orderId), Type.SALE_CONFIRM, new Payload(orderId, payment.id(), request));
        return new Accepted(payment.view(), true);
    }

    private static Accepted replay(Payment result, long order, String client) {
        if (result.order() != order || !client.equals(result.view().clientPaymentId())) {
            throw ShopApiProblem.PAYMENT_IDEMPOTENCY_CONFLICT.exception();
        }
        return new Accepted(result.view(), false);
    }

    public ShopPayment detail(long member, long order, long payment) {
        orders.requireVisible(member, order);
        return payments.get(order, payment).view();
    }

    public ShopPayment.Page list(long member, long order, String client, int page, int size) {
        orders.requireVisible(member, order);
        var rows = payments.list(order, client, page, size);
        boolean more = rows.size() > size;
        return new ShopPayment.Page(more ? rows.subList(0, size) : rows, page, size, more);
    }

    private record Accepted(ShopPayment view, boolean created) {
    }
}