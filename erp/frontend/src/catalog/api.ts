import { CONNECTION_ERROR, csrfToken } from "../auth/client";

const api = "/api/v1/admin/";

export type Page<T> = {
  items: T[];
  page: number;
  size: number;
  hasNext: boolean;
};

export type ReferenceKind = "categories" | "seasons" | "suppliers";
export type Reference = { id: string; code: string; name: string; active: boolean };
export type Sku = {
  skuId: string;
  color: string;
  size: string;
  barcode: string | null;
  purchaseCost: string;
  basePrice: string;
  active: boolean;
};
export type Product = {
  productId: string;
  name: string;
  categoryId: string;
  seasonId: string | null;
  active: boolean;
  skus: Sku[];
};
export type Filters = { q: string; categoryId: string; seasonId: string; active: string };
export type ProductFields = Pick<Product, "name" | "categoryId" | "seasonId">;
export type SkuFields = Pick<Sku, "barcode" | "purchaseCost" | "basePrice">;

export class CatalogError extends Error {
  constructor(readonly status: number, readonly code?: string, message?: string) {
    super(message);
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(api + path, {
    ...init,
    cache: "no-store",
    credentials: "same-origin",
  });
  if (!response.ok) {
    const problem = await response.json().catch(() => null) as { code?: string; message?: string } | null;
    throw new CatalogError(response.status, problem?.code, problem?.message);
  }
  return response.json() as Promise<T>;
}

async function write<T>(path: string, method: "POST" | "PATCH" | "PUT", data: object, idempotencyKey?: string) {
  // 현재 세션의 CSRF 토큰을 요청할 때마다 가져오고 실패한 변경 요청은 자동 재전송하지 않는다.
  const token = await csrfToken();
  return request<T>(path, {
    method,
    headers: {
      "Content-Type": "application/json", "X-CSRF-Token": token,
      ...(idempotencyKey ? { "Idempotency-Key": idempotencyKey } : {}),
    },
    body: JSON.stringify(data),
  });
}

export function listProducts(filters: Filters, page: number, signal: AbortSignal) {
  const search = new URLSearchParams({ page: String(page), size: "20" });
  for (const [name, value] of Object.entries(filters)) if (value) search.set(name, value);
  return request<Page<Product>>("products?" + search, { signal });
}

export function getProduct(id: string, signal: AbortSignal) {
  return request<Product>("products/" + encodeURIComponent(id), { signal });
}

export function createProduct(input: ProductFields) {
  return write<Product>("products", "POST", input);
}

export function updateProduct(id: string, input: Partial<ProductFields & { active: boolean }>) {
  return write<Product>("products/" + encodeURIComponent(id), "PATCH", input);
}

export function createSku(productId: string, input: SkuFields & Pick<Sku, "color" | "size">) {
  return write<Sku>("products/" + encodeURIComponent(productId) + "/skus", "POST", input);
}

export function updateSku(id: string, input: Partial<SkuFields & { active: boolean }>) {
  return write<Sku>("skus/" + encodeURIComponent(id), "PATCH", input);
}

export function listReferencePage(kind: ReferenceKind, { q, page, size }: { q?: string; page: number; size: number }, signal: AbortSignal) {
  const search = new URLSearchParams({ page: String(page), size: String(size) });
  if (q) search.set("q", q);
  return request<Page<Reference>>(kind + "?" + search, { signal });
}

// 선택 상자에 뒷페이지의 카테고리와 시즌도 표시할 수 있도록 명세의 페이지를 순서대로 읽는다.
export async function listReferences(kind: ReferenceKind, signal: AbortSignal) {
  const items: Reference[] = [];
  let page = 0;
  while (true) {
    const result = await listReferencePage(kind, { page, size: 100 }, signal);
    items.push(...result.items);
    if (!result.hasNext) return items;
    page += 1;
  }
}

export function getReference(kind: ReferenceKind, id: string, signal: AbortSignal) {
  return request<Reference>(kind + "/" + encodeURIComponent(id), { signal });
}

export function createReference(kind: ReferenceKind, input: Pick<Reference, "code" | "name">) {
  return write<Reference>(kind, "POST", input);
}

export function updateReference(kind: ReferenceKind, id: string, input: Partial<Pick<Reference, "name" | "active">>) {
  return write<Reference>(kind + "/" + encodeURIComponent(id), "PATCH", input);
}

export function describeCatalogError(error: unknown, duplicate = "이미 등록된 값입니다.", permission = "상품 기준정보 관리 권한이 없습니다.") {
  if (error instanceof CatalogError) {
    if (error.status === 401) return "로그인 세션이 만료되었습니다. 다시 로그인해 주세요.";
    if (error.code === "CSRF_INVALID") return "보안 확인에 실패했습니다. 다시 저장해 주세요.";
    if (error.status === 403) return permission;
    if (error.status === 409) return duplicate;
    if (error.status === 400) return error.message || "입력한 값을 확인해 주세요.";
    if (error.status === 404) return "선택한 기준정보를 찾을 수 없습니다. 목록을 다시 확인해 주세요.";
  }
  return CONNECTION_ERROR;
}

export function isCatalogSessionExpired(error: unknown) {
  return error instanceof CatalogError && error.status === 401;
}

export { request as requestAdmin, write as writeAdmin };
