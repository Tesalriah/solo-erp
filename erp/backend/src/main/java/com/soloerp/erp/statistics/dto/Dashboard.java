package com.soloerp.erp.statistics.dto;

import java.time.LocalDate;

/** 서울 기준 조회일의 재고와 처리 대기 업무를 반환한다. */
public record Dashboard(LocalDate date, long onHandQuantity, long reservedQuantity, long inTransitQuantity,
                        long defectiveQuantity, long totalNormalQuantity, long lowStockCount,
                        long pendingApprovalCount, long openIntegrationIssueCount) {
}
