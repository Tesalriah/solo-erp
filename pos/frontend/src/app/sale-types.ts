export type SaleLine = { externalItemId: string; skuId: string; productName: string; quantity: number; paidAmount: string };
export type Sale = { saleId: string; clientSaleId: string; status: string; integrationStatus: string; completedAt: string | null; items: SaleLine[] };
export type Receipt = { saleId: string; receiptNumber: string; completedAt: string; paidAmount: string; items: SaleLine[] };
export type Page<T> = { items: T[]; page: number; hasNext: boolean };

export const won = new Intl.NumberFormat("ko-KR", { style: "currency", currency: "KRW" });
export const dateTime = new Intl.DateTimeFormat("ko-KR", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Seoul" });
export const saleLabels: Record<string, string> = {
  PENDING_PAYMENT: "결제 대기", PENDING_ERP: "ERP 반영 대기", COMPLETED: "판매 완료",
  CANCEL_PENDING: "취소 반영 대기", CANCELLED: "판매 취소",
};

export function completed(sale: Sale) {
  return sale.status === "COMPLETED" && sale.integrationStatus === "SUCCEEDED";
}
