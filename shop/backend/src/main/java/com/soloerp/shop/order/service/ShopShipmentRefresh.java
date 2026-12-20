package com.soloerp.shop.order.service;

import java.time.Duration;

import com.soloerp.shop.integration.ShopErpSales;
import com.soloerp.shop.order.repository.ShopOrderRepository;
import com.soloerp.shop.order.repository.ShopOrderRepository.Order;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ShopShipmentRefresh {
    private static final Logger log = LoggerFactory.getLogger(ShopShipmentRefresh.class);
    private static final int BATCH_SIZE = 20;
    private static final long BATCH_TIME_NANOS = Duration.ofSeconds(2).toNanos();
    private final ShopOrderRepository orders;
    private final ShopErpSales erp;

    ShopShipmentRefresh(ShopOrderRepository orders, ShopErpSales erp) {
        this.orders = orders;
        this.erp = erp;
    }

    // 회원 범위를 확인한 호출자가 상세를 우선 갱신한다. ERP 조회 실패 때는 기존 주문을 반환한다.
    public void refreshVisible(Order order) {
        try {
            refresh(order);
        } catch (ShopErpSales.Failure failure) {
            log.debug("Shop 주문 출고 상태를 확인하지 못했습니다. 코드={}", failure.getMessage());
        }
    }

    // 한 주기에서 조회 건수와 실행 시간을 제한해 결제·취소 재전송에도 실행 기회를 준다.
    public void refreshDue() {
        long started = System.nanoTime();
        for (Order order : orders.dueForShipmentCheck(BATCH_SIZE)) {
            if (System.nanoTime() - started >= BATCH_TIME_NANOS) {
                break;
            }
            try {
                refresh(order);
            } catch (ShopErpSales.Failure failure) {
                log.debug("Shop 주문 출고 상태를 확인하지 못했습니다. 코드={}", failure.getMessage());
                if (failure.retryable() || "ERP_CREDENTIALS_REJECTED".equals(failure.getMessage())
                        || "ERP_HTTP_403".equals(failure.getMessage())) {
                    break;
                }
            }
        }
    }

    private void refresh(Order order) {
        if (!"CONFIRMED".equals(order.status()) || !orders.claimShipmentCheck(order.id())) {
            return;
        }
        // 호출 중에 트랜잭션을 열어 두지 않는다. 취소로 넘어간 주문에는 늦은 응답을 적용하지 않는다.
        try {
            var shipped = erp.findShipment(order.transaction(), order.reservation(), order.warehouse());
            shipped.ifPresentOrElse(shippedAt -> orders.recordShipment(order.id(), shippedAt),
                    () -> orders.recordShipmentCheckStatus(order.id(), "SUCCEEDED"));
        } catch (ShopErpSales.Failure failure) {
            orders.recordShipmentCheckStatus(order.id(), failure.retryable() ? "RETRY_PENDING" : "REQUIRES_REVIEW");
            throw failure;
        }
    }
}
