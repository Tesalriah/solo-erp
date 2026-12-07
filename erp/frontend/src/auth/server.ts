import { cookies } from "next/headers";
import { ERP_AUTH_PATH, ERP_SESSION_COOKIE, isStaffSession, type StaffSession } from "./contract";

export type ErpAuthAction = "csrf" | "session" | "sessions";

export async function fetchErpAuth(action: ErpAuthAction, init: RequestInit = {}, sessionId?: string) {
  return fetchErp(ERP_AUTH_PATH + "/" + action, init, sessionId);
}

export async function fetchErp(path: string, init: RequestInit = {}, sessionId?: string) {
  const backend = process.env.ERP_BACKEND_URL ?? "http://127.0.0.1:8080";
  const headers = new Headers(init.headers);

  // 다른 서비스 쿠키를 전달하지 않고 ERP가 발급한 세션 쿠키만 사용한다.
  if (sessionId) headers.set("Cookie", ERP_SESSION_COOKIE + "=" + encodeURIComponent(sessionId));

  return fetch(new URL(path, backend), {
    ...init,
    headers,
    cache: "no-store",
    redirect: "manual",
    signal: AbortSignal.timeout(8_000),
  });
}

type SessionResult =
  | { kind: "signed-in"; staff: StaffSession }
  | { kind: "signed-out" }
  | { kind: "unavailable" };

export async function loadStaffSession(): Promise<SessionResult> {
  const sessionId = (await cookies()).get(ERP_SESSION_COOKIE)?.value;
  if (!sessionId) return { kind: "signed-out" };

  try {
    const response = await fetchErpAuth("session", {}, sessionId);
    if (response.status === 401) return { kind: "signed-out" };
    if (!response.ok) return { kind: "unavailable" };

    const staff: unknown = await response.json();
    return isStaffSession(staff) ? { kind: "signed-in", staff } : { kind: "unavailable" };
  } catch {
    return { kind: "unavailable" };
  }
}
