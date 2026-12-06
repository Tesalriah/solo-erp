"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";

import { LOGIN_ID_MAX_LENGTH, PASSWORD_MAX_LENGTH } from "./contract";
import { signIn, signInError } from "./client";

const field =
  "h-10 w-full rounded-md border border-field bg-white px-2.5 text-sm font-normal text-ink outline-none placeholder:text-muted focus:border-brand focus:ring-2 focus:ring-brand-soft";

export function LoginForm() {
  const active = useRef(false);
  const [ready, setReady] = useState(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");

  // 초기 렌더에서 브라우저가 로그인 폼을 기본 방식으로 전송하지 못하게 한다.
  useEffect(() => setReady(true), []);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!ready || active.current) return;

    active.current = true;
    setPending(true);
    setError("");
    const form = new FormData(event.currentTarget);

    try {
      await signIn(String(form.get("loginId") ?? ""), String(form.get("password") ?? ""));
      // 브라우저가 새 쿠키를 저장한 뒤 ERP 진입 화면에서 서버 세션을 다시 확인한다.
      window.location.replace("/");
    } catch (cause) {
      setError(signInError(cause));
      active.current = false;
      setPending(false);
    }
  }

  return (
    <form
      method="post"
      onSubmit={submit}
      aria-busy={pending}
      aria-describedby={error ? "login-error" : undefined}
      className="w-full rounded-[9px] border border-outline bg-white p-6 shadow-xs"
    >
      <h2 className="text-[19px] leading-[1.3] font-bold">ERP 계정으로 로그인</h2>
      <p className="mt-2 text-[13px] leading-relaxed text-muted">발급받은 ERP 직원 계정을 입력해 주세요.</p>
      <fieldset disabled={!ready || pending} className="mt-4 flex min-w-0 flex-col gap-3">
        <label className="grid gap-1 text-xs leading-[1.55] font-bold">
          직원 아이디
          <input
            autoComplete="username"
            name="loginId"
            placeholder="직원 아이디"
            maxLength={LOGIN_ID_MAX_LENGTH}
            required
            className={field}
          />
        </label>
        <label className="grid gap-1 text-xs leading-[1.55] font-bold">
          비밀번호
          <input
            autoComplete="current-password"
            name="password"
            type="password"
            placeholder="비밀번호"
            maxLength={PASSWORD_MAX_LENGTH}
            required
            className={field}
          />
        </label>
        {error && (
          <p id="login-error" role="alert" className="rounded-md border border-danger/20 bg-danger-soft px-3 py-2.5 text-sm text-danger">
            {error}
          </p>
        )}
        <button
          type="submit"
          className="min-h-10 rounded-[7px] bg-brand px-3 text-sm font-bold text-white transition-colors hover:bg-brand-hover focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand disabled:cursor-wait disabled:opacity-65"
        >
          {pending ? "로그인 중…" : "로그인"}
        </button>
      </fieldset>
    </form>
  );
}
