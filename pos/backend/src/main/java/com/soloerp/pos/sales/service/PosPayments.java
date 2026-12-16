package com.soloerp.pos.sales.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import com.soloerp.pos.auth.repository.PosAccountRepository.StoreScope;
import com.soloerp.pos.integration.ErpSaleClient.Confirm;
import com.soloerp.pos.sales.dto.PosPayment;
import com.soloerp.pos.sales.dto.PosReceipt;
import com.soloerp.pos.sales.dto.PosSale;
import com.soloerp.pos.sales.dto.PosSaleSearch;
import com.soloerp.pos.sales.repository.PosPaymentRepository;
import com.soloerp.pos.sales.repository.PosPaymentRepository.Payment;
import com.soloerp.pos.sales.repository.PosSaleOutbox;
import com.soloerp.pos.sales.repository.PosSaleRepository;
import com.soloerp.pos.sales.repository.PosSaleRepository.LineRow;
import com.soloerp.pos.web.PosApiProblem;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PosPayments {
    private final PosPaymentRepository payments;
    private final PosSaleRepository repository;
    private final PosSales sales;
    private final PosSaleOutbox outbox;
    private final PosSaleDispatch dispatch;
    private final TransactionTemplate transactions;

    PosPayments(PosPaymentRepository payments, PosSaleRepository repository, PosSales sales, PosSaleOutbox outbox,
                PosSaleDispatch dispatch, TransactionTemplate transactions) {
        this.payments = payments;
        this.repository = repository;
        this.sales = sales;
        this.outbox = outbox;
        this.dispatch = dispatch;
        this.transactions = transactions;
    }

    public PosPayment pay(StoreScope store, long saleId, String key, String reference) {
        Processed result;
        try {
            result = Objects.requireNonNull(transactions.execute(state -> recordPayment(store, saleId, key, reference)));
        } catch (DuplicateKeyException duplicate) {
            // 다른 판매와 같은 결제 참조 또는 매장 멱등 키를 동시에 사용하면 거래를 되돌린다.
            throw PosApiProblem.SALE_CONFLICT.exception();
        }
        if (result.created()) {
            dispatch.send(PosSaleOutbox.key(saleId));
        }
        return result.payment();
    }

    private Processed recordPayment(StoreScope store, long saleId, String key, String reference) {
        var sale = repository.lockForWrite(store.storeId(), saleId);
        var prior = payments.byKey(store.storeId(), key);
        if (prior.isPresent()) {
            return replay(prior.get(), saleId, reference);
        }
        var sameReference = payments.byReference(reference);
        if (sameReference.isPresent()) {
            var result = replay(sameReference.get(), saleId, reference);
            payments.register(store.storeId(), key, sameReference.get().id());
            return result;
        }
        if (!"PENDING_PAYMENT".equals(sale.status()) || sale.reservationId() == null
                || (sale.reservationLocation() != null && !store.erpLocationCode().equalsIgnoreCase(sale.reservationLocation()))) {
            throw PosApiProblem.SALE_STATE_CONFLICT.exception();
        }
        var items = repository.lines(store.storeId(), List.of(saleId)).stream().map(LineRow::line).toList();
        if (items.isEmpty()) {
            throw PosApiProblem.SALE_STATE_CONFLICT.exception();
        }
        var now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        var paidAt = now.toInstant(ZoneOffset.UTC);
        // 결제 결과, 판매의 전이와 연동 이벤트를 같은 POS DB 트랜잭션에서 저장한다.
        long paymentId = payments.insert(saleId, reference, total(items), now);
        payments.register(store.storeId(), key, paymentId);
        payments.pendingErp(saleId);
        outbox.add(saleId, new Confirm(sale.transactionId(), sale.reservationId(), store.erpLocationCode(),
                reference, paidAt, items));
        return new Processed(payments.detail(saleId, paymentId), true);
    }

    private static Processed replay(Payment payment, long saleId, String reference) {
        if (payment.saleId() != saleId || !reference.equals(payment.view().clientPaymentId())) {
            throw PosApiProblem.SALE_CONFLICT.exception();
        }
        return new Processed(payment.view(), false);
    }

    @Transactional(readOnly = true)
    public PosPayment.Page list(long storeId, long saleId, String reference, String page, String size) {
        sales.detail(storeId, Long.toString(saleId));
        var range = PosSaleSearch.from(null, null, null, null, null, page, size);
        var rows = payments.list(saleId, PosPayment.validateReference(reference), range.page(), range.size());
        return new PosPayment.Page(rows.stream().limit(range.size()).toList(), range.page(), range.size(), rows.size() > range.size());
    }

    @Transactional(readOnly = true)
    public PosPayment detail(long storeId, long saleId, long paymentId) {
        sales.detail(storeId, Long.toString(saleId));
        return payments.detail(saleId, paymentId);
    }

    public PosReceipt receipt(long storeId, long saleId) {
        var sale = sales.detail(storeId, Long.toString(saleId));
        if (!"COMPLETED".equals(sale.status()) || !"SUCCEEDED".equals(sale.integrationStatus()) || sale.completedAt() == null) {
            throw PosApiProblem.SALE_STATE_CONFLICT.exception();
        }
        return new PosReceipt("POS-" + sale.saleId(), sale.saleId(), sale.storeId(), sale.completedAt(),
                total(sale.items()).toPlainString(), sale.items());
    }

    private static BigDecimal total(List<PosSale.Line> items) {
        return items.stream().map(line -> new BigDecimal(line.paidAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private record Processed(PosPayment payment, boolean created) {
    }
}
