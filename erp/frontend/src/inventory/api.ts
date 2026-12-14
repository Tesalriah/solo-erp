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
