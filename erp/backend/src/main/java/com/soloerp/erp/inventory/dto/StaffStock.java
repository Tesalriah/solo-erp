package com.soloerp.erp.inventory.dto;

/** 담당 장소에서 운영자가 확인하는 수량과 예약 보류 상태다. */
public record StaffStock(String skuId, String locationId, int onHandQuantity, int reservedQuantity,
                         int availableQuantity, int defectiveQuantity, int safetyStockQuantity,
                         boolean reservationOnHold) {
}
