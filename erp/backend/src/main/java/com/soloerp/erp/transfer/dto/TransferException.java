package com.soloerp.erp.transfer.dto;

/** 이동 예외의 유형, 승인 수량 요청과 처리 상태다. */
public record TransferException(String exceptionId, String transferId, String skuId, String type, int quantity,
                                String reason, String status, String requestedBy, String approvedBy) {
}
