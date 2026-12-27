import type { NextRequest } from "next/server";

type Context = { params: Promise<{ path: string[] }> };

const routes = new Set(["GET auth/csrf", "GET auth/session", "POST auth/sessions", "DELETE auth/session", "GET products"]);

// 기술용 서비스 토큰은 POS 서버가 관리한다. 브라우저에는 직원 세션과 허용된 업무 경로만 연결한다.
async function forward(request: NextRequest, context: Context) {
  const parts = (await context.params).path;
  const [collection, sku] = parts;
  const path = parts.join("/");
  const stockLookup = request.method === "GET" && collection === "inventories"
    && parts.length === 2 && /^[A-Za-z0-9_-]{1,64}$/.test(sku);
  const reply = new Headers({ "Cache-Control": "no-store" });
  if (!routes.has(request.method + " " + path) && !stockLookup) {
    return new Response(null, { status: 404, headers: reply });
  }

  const headers = new Headers();
  const session = request.cookies.get("SOLOERP_POS_SESSION")?.value;
  if (session) headers.set("Cookie", "SOLOERP_POS_SESSION=" + session);
  for (const name of ["Content-Type", "X-CSRF-Token"]) {
    const value = request.headers.get(name);
    if (value) headers.set(name, value);
  }

  try {
    const url = new URL("/api/v1/" + path, process.env.POS_BACKEND_URL ?? "http://127.0.0.1:8081");
    if (path === "products") {
      for (const name of ["q", "barcode", "page", "size"]) {
        const value = request.nextUrl.searchParams.get(name);
        if (value !== null) url.searchParams.set(name, value);
      }
    }
    const response = await fetch(url, {
      method: request.method,
      headers,
      body: request.method === "POST" ? await request.text() : undefined,
      cache: "no-store",
      redirect: "manual",
      signal: AbortSignal.timeout(10000),
    });
    const content = response.headers.get("Content-Type");
    if (content) reply.set("Content-Type", content);
    for (const cookie of response.headers.getSetCookie()) reply.append("Set-Cookie", cookie);
    return new Response(response.body, { status: response.status, headers: reply });
  } catch {
    return Response.json({ code: "POS_UNAVAILABLE" }, { status: 503, headers: reply });
  }
}

export const GET = forward;
export const POST = forward;
export const DELETE = forward;
