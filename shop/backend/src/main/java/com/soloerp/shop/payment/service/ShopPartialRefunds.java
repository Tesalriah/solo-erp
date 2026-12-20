package com.soloerp.shop.payment.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Locale;

import com.soloerp.shop.integration.ShopErpReturns.Amount;
import com.soloerp.shop.integration.ShopErpReturns.RefundSubmission;
import com.soloerp.shop.payment.repository.ShopPartialRefundRepository;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox.Payload;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox.ReturnRefund;
import com.soloerp.shop.payment.repository.ShopPaymentOutbox.Type;
import com.soloerp.shop.payment.repository.ShopPaymentRepository;
import com.soloerp.shop.returns.repository.ShopReturnRepository;
import com.soloerp.shop.returns.repository.ShopReturnRepository.Row;
import org.springframework.stereotype.Service;

@Service
public class ShopPartialRefunds {
    private final ShopPartialRefundRepository refunds;
    private final ShopPaymentRepository payments;
    private final ShopPaymentOutbox outbox;
    private final ShopReturnRepository returns;

    ShopPartialRefunds(ShopPartialRefundRepository refunds, ShopPaymentRepository payments,
                       ShopPaymentOutbox outbox, ShopReturnRepository returns) {
        this.refunds = refunds;
        this.payments = payments;
        this.outbox = outbox;
        this.returns = returns;
    }

    // 호출자는 원주문을 잠그고 검수 스냅샷을 저장한 트랜잭션에서 환불을 시작한다.
    public void stage(Row row) {
        if (!("INSPECTED".equals(row.status()) || "REFUND_PENDING".equals(row.status()))
                || row.refundIntegration() != null || row.erpReference() == null) {
            return;
        }
        var targets = refunds.targets(row.order(), row.id());
        if (targets.isEmpty()) {
            return;
        }
        var captures = payments.inEffect(row.order());
        var orderTotal = returns.originals(row.order()).stream().map(ShopReturnRepository.Original::paid)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (captures.size() != 1 || !"SUCCEEDED".equals(captures.getFirst().view().status())
                || refunds.hasFullRefund(captures.getFirst().id())
                || orderTotal.compareTo(new BigDecimal(captures.getFirst().view().amount())) != 0) {
            returns.refundIntegration(row.id(), "REQUIRES_REVIEW");
            return;
        }
        var amounts = new ArrayList<Allocated>();
        BigDecimal total = BigDecimal.ZERO;
        for (var target : targets) {
            long cumulative = target.previousQuantity() + target.accepted();
            if (cumulative > target.quantity() || target.previousAmount().compareTo(target.paid()) > 0) {
                returns.refundIntegration(row.id(), "REQUIRES_REVIEW");
                return;
            }
            // 누적 인정 수량의 원 단위 금액에서 앞서 지급한 금액을 뺀다. 마지막 인정 수량이 남은 원을 정산한다.
            var amount = target.paid().multiply(BigDecimal.valueOf(cumulative))
                    .divide(BigDecimal.valueOf(target.quantity()), 0, RoundingMode.DOWN)
                    .subtract(target.previousAmount()).max(BigDecimal.ZERO);
            amounts.add(new Allocated(target.id(), new Amount(target.item().toUpperCase(Locale.ROOT), amount.toPlainString()), amount));
            total = total.add(amount);
        }
        Instant completed = Instant.now().truncatedTo(ChronoUnit.MICROS);
        String key = "shop-return-refund-" + row.id();
        long payment = captures.getFirst().id();
        long refund = refunds.capture(payment, row.id(), key, total, completed);
        for (var allocation : amounts) {
            refunds.addLine(refund, allocation.item(), allocation.amount());
        }
        var submission = new RefundSubmission(key, completed, amounts.stream().map(Allocated::request).toList());
        var send = new ReturnRefund(row.id(), row.erpReference(), row.transaction(), row.refunded().add(total), submission);
        returns.refundIntegration(row.id(), "PENDING");
        outbox.add(key, Type.RETURN_REFUND, new Payload(row.order(), payment, null, null, send));
    }

    private record Allocated(long item, Amount request, BigDecimal amount) {
    }
}
