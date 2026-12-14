import type { NextRequest } from "next/server";

import { ERP_SESSION_COOKIE } from "../../../../../auth/contract";
import { fetchErp } from "../../../../../auth/server";

type Context = { params: Promise<{ segments: string[] }> };
const referenceCollections = new Set(["categories", "seasons", "suppliers", "locations"]);
const numericId = /^[1-9][0-9]{0,18}$/;
const publicCode = /^[A-Za-z0-9_-]{1,64}$/;
const queryNames = ["q", "page", "size", "categoryId", "seasonId", "active", "lowStockOnly", "locationId", "skuId", "status", "externalTransactionId", "referenceId", "from", "to", "supplierId", "purchaseOrderId"];

// 직원 세션이 쓰는 허용된 ERP 업무 경로와 메서드만 전달한다.
function catalogPath(method: string, segments: string[]) {
  const [collection, id, child] = segments;
  if (referenceCollections.has(collection) || collection === "products") {
    if (segments.length === 1 && (method === "GET" || method === "POST")) return collection;
    if (segments.length === 2 && (collection === "locations" ? publicCode : numericId).test(id) && (method === "GET" || method === "PATCH")) {
      return collection + "/" + id;
    }
    if (collection === "products" && segments.length === 3 && numericId.test(id) && child === "skus" && method === "POST") {
      return "products/" + id + "/skus";
    }
  }
  if (collection === "inventories") {
    if (segments.length === 1 && method === "GET") return collection;
    if (!publicCode.test(id ?? "") || !publicCode.test(child ?? "")) return null;
    if (segments.length === 3 && method === "GET") return segments.join("/");
    if (segments.length === 4 && method === "PUT" && segments[3] === "safety-stock") return segments.join("/");
  }
  if (collection === "purchase-orders") {
    if (segments.length === 1 && (method === "GET" || method === "POST")) return collection;
    if (segments.length === 2 && publicCode.test(id) && (method === "GET" || method === "PATCH")) return segments.join("/");
    if (segments.length === 3 && publicCode.test(id) && child === "actions" && method === "POST") return segments.join("/");
  }
  if (collection === "shipments" || collection === "receipts") {
    if (segments.length === 1 && (method === "GET" || method === "POST")) return collection;
    if (segments.length === 2 && method === "GET" && publicCode.test(id)) return segments.join("/");
  }
  if (collection === "inventory-history" && method === "GET" && segments.length === 1) return collection;
  if (collection === "inventory-reservations" && method === "GET") {
    if (segments.length === 1 || (segments.length === 2 && publicCode.test(id))) return segments.join("/");
  }
  if (collection === "skus" && segments.length === 2 && publicCode.test(id) && method === "PATCH") {
    return "skus/" + id;
  }
  return null;
}

async function forward(request: NextRequest, { params }: Context) {
  const path = catalogPath(request.method, (await params).segments);
  const responseHeaders = new Headers({ "Cache-Control": "no-store" });
  if (!path) return new Response(null, { status: 404, headers: responseHeaders });

  const sessionId = request.cookies.get(ERP_SESSION_COOKIE)?.value;
  if (!sessionId) return Response.json({ code: "UNAUTHENTICATED" }, { status: 401, headers: responseHeaders });

  const query = new URLSearchParams();
  for (const name of queryNames) {
    const value = request.nextUrl.searchParams.get(name);
    if (value !== null) query.set(name, value);
  }

  const headers = new Headers();
  for (const name of ["Content-Type", "X-CSRF-Token", "Idempotency-Key"]) {
    const value = request.headers.get(name);
    if (value) headers.set(name, value);
  }

  try {
    const search = query.size ? "?" + query.toString() : "";
    const localOperations = ["shipments", "purchase-orders", "receipts"].includes(path.split("/")[0]);
    const result = await fetchErp((localOperations ? "/api/v1/" : "/api/v1/admin/") + path + search, {
      method: request.method,
      headers,
      body: request.method === "GET" ? undefined : await request.text(),
    }, sessionId);

    for (const name of ["Content-Type", "X-Trace-Id"]) {
      const value = result.headers.get(name);
      if (value) responseHeaders.set(name, value);
    }
    return new Response(result.body, { status: result.status, headers: responseHeaders });
  } catch {
    return Response.json({ code: "ERP_UNAVAILABLE" }, { status: 502, headers: responseHeaders });
  }
}

export const GET = forward;
export const POST = forward;
export const PATCH = forward;
export const PUT = forward;
