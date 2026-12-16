package com.soloerp.pos.sales.service;

import java.util.Objects;

import com.soloerp.pos.auth.repository.PosAccountRepository.StoreScope;
import com.soloerp.pos.integration.ErpReservationClient;
import com.soloerp.pos.sales.dto.PosSale;
import com.soloerp.pos.sales.repository.PosSaleCancellationRepository;
import com.soloerp.pos.sales.repository.PosSaleCancellationRepository.Request;
import com.soloerp.pos.sales.repository.PosSaleRepository;
import com.soloerp.pos.web.PosApiProblem;
import com.soloerp.pos.web.PosApiProblem.PosApiException;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PosSaleCancellation {
    private final PosSaleRepository sales;
    private final PosSaleCancellationRepository requests;
    private final PosSales read;
    private final ErpReservationClient erp;
    private final TransactionTemplate transactions;

    PosSaleCancellation(PosSaleRepository sales, PosSaleCancellationRepository requests, PosSales read,
                        ErpReservationClient erp, TransactionTemplate transactions) {
        this.sales = sales;
        this.requests = requests;
        this.read = read;
        this.erp = erp;
        this.transactions = transactions;
    }

    public PosSale cancel(StoreScope store, long saleId, String key, String reason) {
        var cancellation = start(store, saleId, key, reason);
        if (!cancellation.completed()) {
            try {
                erp.release(saleId, cancellation.reservationId());
            } catch (PosApiException failure) {
                if (failure.problem() != PosApiProblem.ERP_UNAVAILABLE) {
                    transactions.executeWithoutResult(status -> requests.review(store.storeId(), saleId));
                }
                throw failure;
            }
            transactions.executeWithoutResult(status -> requests.complete(store.storeId(), saleId));
        }
        return read.detail(store.storeId(), Long.toString(saleId));
    }

    private Cancellation start(StoreScope store, long saleId, String key, String reason) {
        try {
            return Objects.requireNonNull(transactions.execute(status -> record(store, saleId, key, reason)));
        } catch (DuplicateKeyException duplicate) {
            throw PosApiProblem.SALE_CONFLICT.exception();
        }
    }

    private Cancellation record(StoreScope store, long saleId, String key, String reason) {
        var sale = sales.lockForWrite(store.storeId(), saleId);
        var sameKey = requests.byKey(store.storeId(), key);
        sameKey.ifPresent(existing -> verify(existing, saleId, reason));
        var previous = requests.bySale(store.storeId(), saleId);
        previous.ifPresent(existing -> verify(existing, saleId, reason));
        if (previous.isEmpty() && !"PENDING_PAYMENT".equals(sale.status())) {
            throw PosApiProblem.SALE_STATE_CONFLICT.exception();
        }
        if (previous.isPresent() && !"CANCEL_PENDING".equals(sale.status()) && !"CANCELLED".equals(sale.status())) {
            throw PosApiProblem.SALE_STATE_CONFLICT.exception();
        }
        if (sale.reservationId() == null || (sale.reservationLocation() != null
                && !store.erpLocationCode().equalsIgnoreCase(sale.reservationLocation()))) {
            throw PosApiProblem.SALE_STATE_CONFLICT.exception();
        }
        if (sameKey.isEmpty()) {
            requests.register(store.storeId(), saleId, key, reason);
        }
        // 결제가 끼어들 수 없도록 취소 대기를 커밋한 뒤 ERP 예약을 해제한다.
        requests.pending(store.storeId(), saleId);
        return new Cancellation(sale.reservationId(), "CANCELLED".equals(sale.status()));
    }

    private static void verify(Request request, long saleId, String reason) {
        if (request.saleId() != saleId || !Objects.equals(request.reason(), reason)) {
            throw PosApiProblem.SALE_CONFLICT.exception();
        }
    }

    private record Cancellation(String reservationId, boolean completed) {
    }
}
