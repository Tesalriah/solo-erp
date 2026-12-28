export type Session = { employeeId: string; displayName: string; storeId: string; locationId: string };
export type Sku = { skuId: string; barcode: string | null; color: string; size: string; basePrice: string };
export type ProductPage = {
  items: { productId: string; name: string; skus: Sku[] }[];
  page: number;
  hasNext: boolean;
};
export type Stock = { skuId: string; locationId: string; availableQuantity: number; reservationAvailable: boolean };

export class PosError extends Error {
  constructor(readonly status: number, readonly code?: string) {
    super("POS 요청 실패");
  }
}

export function posConnectionMessage(error: unknown): string | undefined {
  if (error instanceof PosError && error.code === "ERP_UNAVAILABLE") {
    return "ERP에 연결할 수 없어 매장 업무를 보류했어요. 연결이 복구되면 같은 거래를 다시 확인해 주세요.";
  }
  if (error instanceof PosError && error.code === "POS_UNAVAILABLE") {
    return "POS 서버 응답을 확인하지 못했어요. 연결이 복구되면 같은 거래를 다시 확인해 주세요.";
  }
}

export async function pos<T>(path: string, options?: RequestInit): Promise<T> {
  const response = await fetch("/api/pos/" + path, { cache: "no-store", ...options });
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    throw new PosError(response.status, problem?.code);
  }
  if (response.status === 204) return undefined as T;
  return response.json();
}

// 로그인 성공 시 교체되는 세션에 맞춰 변경 요청 직전에 CSRF 토큰을 조회한다.
export async function changeSession<T>(method: "POST" | "DELETE", credentials?: { loginId: string; password: string }) {
  const { token } = await pos<{ token: string }>("auth/csrf");
  return pos<T>(method === "POST" ? "auth/sessions" : "auth/session", {
    method,
    headers: { "Content-Type": "application/json", "X-CSRF-Token": token },
    body: credentials && JSON.stringify(credentials),
  });
}

export async function saleCommand<T>(path: string, id: string, body: object) {
  const { token } = await pos<{ token: string }>("auth/csrf");
  return pos<T>(path, {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-CSRF-Token": token, "Idempotency-Key": id },
    body: JSON.stringify(body),
  });
}

export async function stockFor(skuId: string, signal: AbortSignal) {
  try {
    return await pos<Stock>("inventories/" + encodeURIComponent(skuId), { signal });
  } catch (error) {
    if (error instanceof PosError && error.status === 404) return null;
    throw error;
  }
}
