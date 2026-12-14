import { requestAdmin, writeAdmin, type Page } from "../catalog/api";
import type { Reservation } from "../inventory/api";

/** 확정된 ERP 출고의 예약 참조와 실제 출고한 품목을 표시한다. */
export type Shipment = Pick<Reservation, "reservationId" | "externalTransactionId" | "locationId" | "items"> & {
  shipmentId: string;
  shippedAt: string;
};

export function listShipments(page: number, signal: AbortSignal) {
  return requestAdmin<Page<Shipment>>("shipments?" + new URLSearchParams({ page: String(page), size: "20" }), { signal });
}

export function getShipment(id: string, signal: AbortSignal) {
  return requestAdmin<Shipment>("shipments/" + encodeURIComponent(id), { signal });
}

export function confirmShipment(reservationId: string, key: string) {
  return writeAdmin<Shipment>("shipments", "POST", { reservationId }, key);
}
