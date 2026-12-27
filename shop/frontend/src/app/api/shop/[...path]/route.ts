import { NextResponse, type NextRequest } from "next/server";

type Context = { params: Promise<{ path: string[] }> };
const cookieName = "SOLOERP_SHOP_CUSTOMER";
const noStore = { "Cache-Control": "no-store" };
const numericId = /^[1-9][0-9]{0,18}$/;
const skuId = /^[A-Za-z0-9_-]{1,64}$/;
const allowed = new Set([
  "GET products", "POST members", "POST auth/sessions", "GET auth/session", "DELETE auth/session",
  "GET cart", "GET orders", "POST orders",
]);

function originMatches(request: NextRequest) {
  const origin = request.headers.get("origin");
  if (!origin) return false;
  try {
    const url = new URL(origin);
    return ["http:", "https:"].includes(url.protocol) && url.host === request.headers.get("host");
  } catch {
    return false;
  }
}

// 브라우저 쿠키를 읽는 변경 요청에는 같은 출처가 필요하다. 백엔드에는 회원 JWT를 Bearer로 전달한다.
async function forward(request: NextRequest, context: Context) {
  const { path: parts } = await context.params;
  const [root, child, id] = parts;
  const path = parts.join("/");
  const method = request.method;
  const publicProduct = method === "GET" && root === "products"
    && (parts.length === 1 || (parts.length === 2 && numericId.test(child)));
  const orderRoute = root === "orders" && numericId.test(child ?? "") && (
    (method === "GET" && (parts.length === 2
      || (parts.length === 3 && ["payments", "returns"].includes(id))
      || (parts.length === 4 && id === "returns" && numericId.test(parts[3]))))
    || (method === "POST" && parts.length === 3 && ["payments", "cancellations", "returns"].includes(id))
  );
  const cartLine = ["PUT", "DELETE"].includes(method) && root === "cart" && child === "items"
    && parts.length === 3 && skuId.test(id);
  if (!allowed.has(method + " " + path) && !publicProduct && !orderRoute && !cartLine) {
    return new Response(null, { status: 404, headers: noStore });
  }
  if (method !== "GET" && !originMatches(request)) {
    return NextResponse.json({ code: "FORBIDDEN_ORIGIN" }, { status: 403, headers: noStore });
  }

  const authenticate = method === "POST" && ["auth/sessions", "members"].includes(path);
  const logout = method === "DELETE" && path === "auth/session";
  const token = request.cookies.get(cookieName)?.value;
  if (!publicProduct && !authenticate && !token) {
    return NextResponse.json({ code: "UNAUTHENTICATED" }, { status: 401, headers: noStore });
  }

  const headers = new Headers();
  if (token && !publicProduct && !authenticate) headers.set("Authorization", "Bearer " + token);
  for (const name of ["Content-Type", "Idempotency-Key"]) {
    const value = request.headers.get(name);
    if (value) headers.set(name, value);
  }

  try {
    const url = new URL("/api/v1/" + path, process.env.SHOP_BACKEND_URL ?? "http://127.0.0.1:8082");
    const queryNames = path === "products" ? ["q", "categoryId", "page", "size"]
      : path === "orders" && method === "GET" ? ["clientOrderId", "page", "size"]
      : id === "payments" && method === "GET" ? ["clientPaymentId", "page", "size"]
      : id === "returns" && method === "GET" ? ["clientReturnId", "page", "size"] : [];
    for (const name of queryNames) {
      const value = request.nextUrl.searchParams.get(name);
      if (value !== null) url.searchParams.set(name, value);
    }
    const upstream = await fetch(url, {
      method, headers, cache: "no-store", redirect: "manual",
      body: method === "POST" || method === "PUT" ? await request.text() : undefined,
      signal: AbortSignal.timeout(10000),
    });
    const secure = process.env.SHOP_COOKIE_SECURE === "true" || request.headers.get("origin")?.startsWith("https://");
    const options = { httpOnly: true, sameSite: "lax" as const, secure, path: "/" };

    if (authenticate && upstream.ok) {
      const { accessToken, expiresIn, member } = await upstream.json();
      const response = NextResponse.json(member, { status: upstream.status, headers: noStore });
      response.cookies.set(cookieName, accessToken, { ...options, maxAge: expiresIn });
      return response;
    }
    if (logout && (upstream.ok || upstream.status === 401)) {
      const response = new NextResponse(null, { status: 204, headers: noStore });
      response.cookies.set(cookieName, "", { ...options, maxAge: 0 });
      return response;
    }
    const responseHeaders = new Headers(noStore);
    const type = upstream.headers.get("Content-Type");
    if (type) responseHeaders.set("Content-Type", type);
    return new Response(upstream.body, { status: upstream.status, headers: responseHeaders });
  } catch {
    return NextResponse.json({ code: "SHOP_UNAVAILABLE" }, { status: 503, headers: noStore });
  }
}

export const GET = forward;
export const POST = forward;
export const PUT = forward;
export const DELETE = forward;
