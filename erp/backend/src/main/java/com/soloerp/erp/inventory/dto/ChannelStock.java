package com.soloerp.erp.inventory.dto;

/** 채널에 공개하는 수량과 예약 가능 여부다. */
public record ChannelStock(String skuId, String locationId, int availableQuantity, boolean reservationAvailable) {
}
