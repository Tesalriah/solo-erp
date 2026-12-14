package com.soloerp.erp.reservation.service;

import com.soloerp.erp.idempotency.repository.OperationMemos;
import com.soloerp.erp.reservation.repository.ReservationRepository;
import com.soloerp.erp.web.ApiProblem;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class ReservationMaintenance {
    private static final Logger log = LoggerFactory.getLogger(ReservationMaintenance.class);

    private final OperationMemos memos;
    private final ReservationRepository repository;
    private final ChannelReservations reservations;

    ReservationMaintenance(ReservationRepository repository, ChannelReservations reservations, OperationMemos memos) {
        this.repository = repository;
        this.memos = memos;
        this.reservations = reservations;
    }

    // 결제 미확정 Shop 예약만 정리한다. 서버를 재시작해도 DB에 남은 만료 시각으로 복구한다.
    @Scheduled(fixedDelayString = "${erp.reservation.expiry-delay-ms:15000}")
    public void expire() {
        for (String code : repository.expiredShopCodes()) {
            try {
                reservations.expireShop(code);
            } catch (ApiProblem error) {
                log.warn("만료 예약을 처리하지 못했습니다. 예약 코드 {}", code);
            }
        }
    }

    @Scheduled(fixedDelayString = "${erp.reservation.memo-cleanup-delay-ms:3600000}")
    public void purgeCompletedMemos() {
        memos.purgeMemos();
    }
}
