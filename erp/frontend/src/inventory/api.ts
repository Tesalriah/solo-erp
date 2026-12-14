import { requestAdmin, writeAdmin, type Page } from "../catalog/api";

export type Stock = {
  skuId: string;
  locationId: string;
  onHandQuantity: number;
  reservedQuantity: number;
  availableQuantity: number;
  defectiveQuantity: number;
  safetyStockQuantity: number;
  reservationOnHold: boolean;
};

export function listStock(sku: string, low: boolean, page: number, signal: AbortSignal) {
  const query = new URLSearchParams({ page: String(page), size: "20" });
  if (sku) query.set("skuId", sku);
  if (low) query.set("lowStockOnly", "true");
  return requestAdmin<Page<Stock>>("inventories?" + query, { signal });
}

function stockPath(stock: Pick<Stock, "locationId" | "skuId">) {
  return "inventories/" + encodeURIComponent(stock.locationId) + "/" + encodeURIComponent(stock.skuId);
}

export function getStock(stock: Pick<Stock, "locationId" | "skuId">, signal: AbortSignal) {
  return requestAdmin<Stock>(stockPath(stock), { signal });
}

export function setSafetyStock(stock: Stock, safetyStockQuantity: number) {
  return writeAdmin<Stock>(stockPath(stock) + "/safety-stock", "PUT", { safetyStockQuantity });
}

export type ReservationStatus = "ACTIVE" | "CONFIRMED" | "CONSUMED" | "RELEASED" | "EXPIRED";

// 두 직원 조회 API가 공통으로 반환하는 공개 예약 식별자와 품목 정보다.
export type Reservation = {
  reservationId: string;
  reservationRequestId: string;
  externalTransactionId: string;
  locationId: string;
  status: ReservationStatus;
  items: { skuId: string; quantity: number }[];
  createdAt: string;
  expiresAt: string | null;
};

export function listReservations(externalId: string, status: string, page: number, signal: AbortSignal) {
  const query = new URLSearchParams({ page: String(page), size: "20" });
  if (externalId) query.set("externalTransactionId", externalId);
  if (status) query.set("status", status);
  return requestAdmin<Page<Reservation>>("inventory-reservations?" + query, { signal });
}

export function getReservation(id: string, signal: AbortSignal) {
  return requestAdmin<Reservation>("inventory-reservations/" + encodeURIComponent(id), { signal });
}
