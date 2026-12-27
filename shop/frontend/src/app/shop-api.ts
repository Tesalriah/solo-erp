export type Member = { memberId: string; displayName: string; email: string };
export type Sku = { skuId: string; color: string; size: string; basePrice: string };
export type Product = { productId: string; name: string; categoryId: string; skus: Sku[] };
export type Page<T> = { items: T[]; page: number; hasNext: boolean };
export type Cart = { items: { skuId: string; productName: string; quantity: number; unitPrice: string; reservationAvailable: boolean }[] };
export type Order = {
  orderId: string; status: string; integrationStatus: string; reservationExpiresAt: string | null; shippedAt: string | null;
  items: { externalItemId: string; skuId: string; productName: string; quantity: number; paidAmount: string }[];
};
export class ShopError extends Error {
  constructor(readonly status: number, readonly code?: string) { super("Shop 요청 실패"); }
}

export async function shop<T>(path: string, request?: RequestInit): Promise<T> {
  const response = await fetch("/api/shop/" + path, { cache: "no-store", ...request });
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    throw new ShopError(response.status, problem?.code);
  }
  return response.status === 204 ? undefined as T : response.json();
}

export function json(method: "POST" | "PUT", body: object, idempotencyKey?: string): RequestInit {
  const headers = new Headers({ "Content-Type": "application/json" });
  if (idempotencyKey) headers.set("Idempotency-Key", idempotencyKey);
  return { method, headers, body: JSON.stringify(body) };
}

export const won = new Intl.NumberFormat("ko-KR", { style: "currency", currency: "KRW" });

export function explain(error: unknown) {
  if (!(error instanceof ShopError)) return "연결을 확인한 뒤 다시 시도해 주세요.";
  switch (error.code) {
    case "INVALID_CREDENTIALS": return "이메일과 비밀번호를 확인해 주세요.";
    case "MEMBER_EMAIL_CONFLICT": return "이미 가입된 이메일입니다.";
    case "INSUFFICIENT_STOCK": return "예약할 수 있는 재고가 부족합니다.";
    case "RESERVATION_ON_HOLD": return "재고가 보류 중입니다. 잠시 뒤 확인해 주세요.";
    case "RESERVATION_REJECTED": return "일부 상품을 예약할 수 없습니다. 장바구니를 확인해 주세요.";
    case "STATE_CONFLICT": return "장바구니가 변경됐습니다. 다시 확인해 주세요.";
    case "OPERATION_IN_PROGRESS": return "같은 주문을 처리 중입니다. 잠시 뒤 다시 확인해 주세요.";
    default:
      if (error.status === 503) return "서버에 연결할 수 없습니다. 잠시 뒤 다시 시도해 주세요.";
      if (error.status === 404) return "해당 상품이나 주문을 찾을 수 없습니다.";
      if (error.status === 400) return "입력값을 확인해 주세요.";
      return "요청을 처리하지 못했습니다. 잠시 뒤 다시 시도해 주세요.";
  }
}
