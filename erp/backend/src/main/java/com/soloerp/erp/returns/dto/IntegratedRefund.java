package com.soloerp.erp.returns.dto;

import java.time.Instant;
import java.util.List;

/** 완료 환불의 ERP 식별자와 채널 환불 참조, 품목별 확정 금액이다. */
public record IntegratedRefund(String refundId, String externalRefundId, String returnId, Instant completedAt,
                               List<RefundConfirmation.Line> items) {
}
