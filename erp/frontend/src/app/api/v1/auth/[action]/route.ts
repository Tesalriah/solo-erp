import type { NextRequest } from "next/server";

import { ERP_SESSION_COOKIE } from "../../../../../auth/contract";
import { fetchErpAuth, type ErpAuthAction } from "../../../../../auth/server";

type Context = { params: Promise<{ action: string }> };

async function forward(request: NextRequest, action: ErpAuthAction) {
  const headers = new Headers();
  const contentType = request.headers.get("Content-Type");
  const csrf = request.headers.get("X-CSRF-Token");
  if (contentType) headers.set("Content-Type", contentType);
  if (csrf) headers.set("X-CSRF-Token", csrf);

  try {
    const upstream = await fetchErpAuth(
      action,
      {
        method: request.method,
        headers,
        body: request.method === "POST" ? await request.text() : undefined,
      },
      request.cookies.get(ERP_SESSION_COOKIE)?.value,
    );
    const responseHeaders = new Headers({ "Cache-Control": "no-store" });
    for (const name of ["Content-Type", "X-Trace-Id"]) {
      const value = upstream.headers.get(name);
      if (value) responseHeaders.set(name, value);
    }
    // 세션 ID 교체와 만료를 브라우저 쿠키 저장소에 그대로 반영한다.
    for (const cookie of upstream.headers.getSetCookie()) responseHeaders.append("Set-Cookie", cookie);

    return new Response(upstream.body, { status: upstream.status, headers: responseHeaders });
  } catch {
    return Response.json({ code: "ERP_UNAVAILABLE" }, { status: 502, headers: { "Cache-Control": "no-store" } });
  }
}

export async function GET(request: NextRequest, { params }: Context) {
  const { action } = await params;
  return action === "csrf" || action === "session"
    ? forward(request, action)
    : new Response(null, { status: 404 });
}

export async function POST(request: NextRequest, { params }: Context) {
  return (await params).action === "sessions"
    ? forward(request, "sessions")
    : new Response(null, { status: 404 });
}

export async function DELETE(request: NextRequest, { params }: Context) {
  return (await params).action === "session"
    ? forward(request, "session")
    : new Response(null, { status: 404 });
}
