"use client";

import { useCallback, useEffect, useState, type FormEvent, type ReactNode } from "react";
import Link from "next/link";
import { Catalog } from "./catalog";
import { ReceiptView, SaleDetails, SalesHistory } from "./sales-views";
import { changeSession, pos, PosError, type Session } from "./pos-api";

type Access = "loading" | "login" | "store" | "unavailable";

function SignInPanel({ title, subtitle, children, note }: {
  title: string; subtitle: string; children: ReactNode; note: ReactNode;
}) {
  return (
    <main className="mx-auto max-w-5xl px-6 py-7">
      <h1 className="text-[26px] font-bold">{title}</h1>
      <p className="mb-6 text-sm text-muted">{subtitle}</p>
      <div className="grid gap-4 md:grid-cols-[3fr_2fr]">
        <section className="rounded-lg border border-outline bg-white p-6">{children}</section>
        <aside className="rounded-lg border border-outline bg-brand-soft p-6">{note}</aside>
      </div>
    </main>
  );
}

export function StoreWorkspace({ view, saleId }: { view: "sell" | "sales" | "detail" | "receipt"; saleId?: string }) {
  const [access, setAccess] = useState<Access>("loading");
  const [session, setSession] = useState<Session | null>(null);
  const [message, setMessage] = useState("");
  const [pending, setPending] = useState(false);

  async function checkSession(signal?: AbortSignal) {
    try {
      const staff = await pos<Session>("auth/session", { signal });
      if (signal?.aborted) return;
      setSession(staff);
      setAccess("store");
    } catch (error) {
      if (signal?.aborted) return;
      if (error instanceof PosError && (error.status === 401 || error.status === 403)) {
        setSession(null);
        setAccess("login");
        setMessage(error.status === 403 ? "현재 매장에서 업무를 진행할 권한이 없습니다." : "");
      } else {
        setAccess("unavailable");
      }
    }
  }

  useEffect(() => {
    const request = new AbortController();
    void checkSession(request.signal);
    return () => request.abort();
  }, []);

  async function login(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending) return;
    const form = new FormData(event.currentTarget);
    setMessage("");
    setPending(true);
    try {
      const staff = await changeSession<Session>("POST", {
        loginId: String(form.get("loginId")).trim(),
        password: String(form.get("password")),
      });
      setSession(staff);
      setAccess("store");
    } catch (error) {
      if (!(error instanceof PosError) || error.status >= 500) setAccess("unavailable");
      else if (error.status === 403) setMessage("현재 매장에서 업무를 진행할 권한이 없습니다.");
      else setMessage("직원 아이디와 비밀번호를 확인해 주세요.");
    } finally {
      setPending(false);
    }
  }

  async function logout() {
    setPending(true);
    setMessage("");
    try {
      await changeSession<void>("DELETE");
      setSession(null);
      setAccess("login");
    } catch {
      setMessage("로그아웃하지 못했습니다. 연결 상태를 확인한 뒤 다시 시도해 주세요.");
    } finally {
      setPending(false);
    }
  }

  const handleCatalogError = useCallback((error: unknown) => {
    if (!(error instanceof PosError) || error.status >= 500) {
      setAccess("unavailable");
    } else if (error.status === 401 || error.status === 403) {
      setSession(null);
      setAccess("login");
      setMessage(error.status === 403 ? "현재 매장에서 업무를 진행할 권한이 없습니다." : "다시 로그인해 주세요.");
    }
  }, []);

  return (
    <>
      <header className="flex min-h-[62px] flex-wrap items-center justify-between gap-x-5 gap-y-2 bg-navy px-6 py-3 text-sm text-white print:hidden">
        <span className="font-bold">니즈패션 POS</span>
        {access === "store" ? <nav aria-label="매장 업무" className="flex items-center gap-4 text-slate-100">
          <Link href="/" aria-current={view === "sell" ? "page" : undefined} className={view === "sell" ? "font-bold underline underline-offset-4" : ""}>판매</Link>
          <Link href="/sales" aria-current={view !== "sell" ? "page" : undefined} className={view !== "sell" ? "font-bold underline underline-offset-4" : ""}>매장 거래</Link>
        </nav> : <span className="text-slate-100">직원 로그인</span>}
        {session ? (
          <div className="flex flex-wrap items-center gap-3">
            <span>{session.locationId} · {session.displayName}</span>
            <button type="button" className="cursor-pointer underline underline-offset-4 disabled:opacity-50" disabled={pending} onClick={logout}>
              로그아웃
            </button>
          </div>
        ) : <span className="text-slate-200">매장 POS</span>}
      </header>
      {message && <p role="alert" className="mx-auto max-w-6xl px-6 pt-4 text-sm text-red-800">{message}</p>}
      {access === "loading" && <p role="status" className="mx-auto max-w-5xl px-6 py-8">직원 로그인 상태를 확인하고 있습니다.</p>}
      {access === "login" && (
        <SignInPanel title="직원 로그인" subtitle="매장 업무 시작" note={
          <>
            <h2 className="mb-2 font-bold">매장 권한 확인</h2>
            <p className="text-sm leading-relaxed text-muted">소속 매장에서 판매와 반품을 처리할 수 있습니다.</p>
          </>
        }>
          <h2 className="mb-2 font-bold">POS 계정으로 로그인</h2>
          <p className="mb-5 text-sm text-muted">로그인하면 ERP의 현재 재직 상태와 소속 매장을 확인합니다.</p>
          <form className="grid gap-3" onSubmit={login}>
            <label className="grid gap-1 text-sm font-semibold">직원 아이디
              <input className="pos-input font-normal" name="loginId" autoComplete="username" required />
            </label>
            <label className="grid gap-1 text-sm font-semibold">비밀번호
              <input className="pos-input font-normal" name="password" type="password" autoComplete="current-password" required />
            </label>
            <button className="pos-button mt-1" disabled={pending}>{pending ? "확인 중…" : "로그인"}</button>
          </form>
        </SignInPanel>
      )}
      {access === "unavailable" && (
        <SignInPanel title="매장 연결 확인" subtitle="매장 업무 보류" note={
          <>
            <h2 className="mb-2 font-bold">일시 연결 장애</h2>
            <p className="text-sm leading-relaxed text-muted">연결이 복구되면 재직 상태와 매장 권한을 다시 확인합니다.</p>
          </>
        }>
          <h2 className="mb-2 font-bold">서버 상태 확인이 필요합니다</h2>
          <p className="mb-5 text-sm text-muted">상품과 매장 재고를 확인할 수 없습니다.</p>
          <button className="pos-button w-full" onClick={() => { setAccess("loading"); void checkSession(); }}>
            연결 상태 다시 확인
          </button>
        </SignInPanel>
      )}
      {access === "store" && session && view === "sell" && <Catalog session={session} onAccessError={handleCatalogError} />}
      {access === "store" && session && view === "sales" && <SalesHistory onAccessError={handleCatalogError} />}
      {access === "store" && session && view === "detail" && saleId && <SaleDetails saleId={saleId} session={session} onAccessError={handleCatalogError} />}
      {access === "store" && session && view === "receipt" && saleId && <ReceiptView saleId={saleId} location={session.locationId} onAccessError={handleCatalogError} />}
    </>
  );
}
