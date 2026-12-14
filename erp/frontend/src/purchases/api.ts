import { requestAdmin, writeAdmin, type Page } from "../catalog/api";

export const orderStatuses = {
  DRAFT: "초안",
  SUBMITTED: "승인 대기",
  APPROVED: "승인",
  REJECTED: "반려",
  CONFIRMED: "발주 확정",
  PARTIALLY_RECEIVED: "부분 입고",
  RECEIVED: "입고 완료",
  REMAINDER_CANCELLED: "잔량 취소",
  CANCELLED: "취소",
};
export type OrderStatus = keyof typeof orderStatuses;
export type OrderItem = {
  purchaseItemId: string; skuId: string; orderedQuantity: number; receivedQuantity: number;
  cancelledQuantity: number; remainingQuantity: number;
};
export type ReceivableOrder = { purchaseOrderId: string; status: OrderStatus; items: OrderItem[] };
export type PurchaseOrder = Omit<ReceivableOrder, "items"> & {
  supplierId: string; requestedBy: string; approvedBy: string | null; createdAt: string;
  items: (OrderItem & { unitCost: string })[];
};
export type Receipt = {
  receiptId: string; purchaseOrderId: string; locationId: string; confirmedAt: string;
  items: { purchaseItemId: string; quantity: number }[];
};
export type Draft = { supplierId: string; items: { skuId: string; quantity: number; unitCost: string }[] };
export type Action = "SUBMIT" | "APPROVE" | "REJECT" | "CONFIRM" | "CANCEL_REMAINDER";
export const actionLabels: Record<Action, string> = {
  SUBMIT: "승인 요청", APPROVE: "승인", REJECT: "반려", CONFIRM: "발주 확정", CANCEL_REMAINDER: "미입고 잔량 취소",
};

function list<T>(path: string, filters: Record<string, string>, page: number, signal: AbortSignal) {
  const query = new URLSearchParams({ page: String(page), size: "20" });
  for (const [key, value] of Object.entries(filters)) if (value) query.set(key, value);
  return requestAdmin<Page<T>>(path + "?" + query, { signal });
}

export function listOrders(supplierId: string, status: string, page: number, signal: AbortSignal) {
  return list<PurchaseOrder>("purchase-orders", { supplierId, status }, page, signal);
}

export function listReceivable(purchaseOrderId: string, page: number, signal: AbortSignal) {
  return list<ReceivableOrder>("receipts/eligible-purchase-orders", { purchaseOrderId }, page, signal);
}

export function listReceipts(purchaseOrderId: string, page: number, signal: AbortSignal) {
  return list<Receipt>("receipts", { purchaseOrderId }, page, signal);
}

const orderPath = (id: string) => "purchase-orders/" + encodeURIComponent(id);

export function requestId() {
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), (value) => value.toString(16).padStart(2, "0")).join("");
}

export function createDraft(input: Draft, key: string) {
  return writeAdmin<PurchaseOrder>("purchase-orders", "POST", { ...input, purchaseRequestId: key }, key);
}

export function editDraft(id: string, input: Draft) {
  return writeAdmin<PurchaseOrder>(orderPath(id), "PATCH", input);
}

export function orderAction(id: string, action: Action, reason: string, key: string) {
  return writeAdmin<PurchaseOrder>(orderPath(id) + "/actions", "POST", { action, ...(reason ? { reason } : {}) }, key);
}

export function confirmReceipt(purchaseOrderId: string, locationId: string, items: Receipt["items"], key: string) {
  return writeAdmin<Receipt>("receipts", "POST", { receiptRequestId: key, purchaseOrderId, locationId, items }, key);
}
