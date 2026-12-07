import { ERP_AUTH_PATH } from "./contract";

export const CONNECTION_ERROR = "ERP 서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.";

class AuthRequestError extends Error {
  constructor(
    readonly status: number,
    readonly code?: string,
  ) {
    super(code ?? "ERP_AUTH_REQUEST_FAILED");
  }
}

async function authRequest(action: string, init?: RequestInit) {
  const response = await fetch(ERP_AUTH_PATH + "/" + action, {
    ...init,
    cache: "no-store",
    credentials: "same-origin",
  });

  if (!response.ok) {
    const error = (await response.json().catch(() => null)) as { code?: string } | null;
    throw new AuthRequestError(response.status, error?.code);
  }
}

export async function csrfToken() {
  const response = await fetch(ERP_AUTH_PATH + "/csrf", {
    cache: "no-store",
    credentials: "same-origin",
  });
  if (!response.ok) throw new AuthRequestError(response.status);

  const data = (await response.json()) as { token?: string };
  if (!data.token) throw new Error("Missing ERP CSRF token");
  return data.token;
}

export async function signIn(loginId: string, password: string) {
  await authRequest("sessions", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-CSRF-Token": await csrfToken() },
    body: JSON.stringify({ loginId, password }),
  });
}

export async function signOut() {
  try {
    // 로그인으로 기존 토큰이 폐기되므로 로그아웃에는 현재 세션의 토큰을 새로 받는다.
    await authRequest("session", {
      method: "DELETE",
      headers: { "X-CSRF-Token": await csrfToken() },
    });
  } catch (error) {
    if (!(error instanceof AuthRequestError && error.status === 401)) throw error;
  }
}

export function signInError(error: unknown) {
  if (error instanceof AuthRequestError) {
    if (error.status === 401) return "아이디 또는 비밀번호를 확인해 주세요.";
    if (error.status === 400) return "입력한 아이디와 비밀번호의 형식을 확인해 주세요.";
    if (error.code === "CSRF_INVALID") return "로그인 보안 확인에 실패했습니다. 다시 시도해 주세요.";
  }
  return CONNECTION_ERROR;
}
