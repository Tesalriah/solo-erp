import Link from "next/link";
import type { ReactNode } from "react";

import { describeCatalogError, isCatalogSessionExpired } from "./api";

export const outlineButton = "inline-flex min-h-[34px] items-center justify-center rounded-[7px] border border-dashboard-frame bg-white px-3 py-1.5 text-xs font-bold text-dashboard-control outline-offset-2 outline-brand hover:bg-dashboard-active disabled:cursor-not-allowed disabled:opacity-60";
export const selectedButton = "inline-flex min-h-[34px] items-center justify-center rounded-[7px] border border-brand/30 bg-dashboard-active px-3 py-1.5 text-xs font-extrabold text-dashboard-active-text outline-offset-2 outline-brand";
export const primaryButton = "inline-flex min-h-[34px] items-center justify-center rounded-[7px] border border-brand bg-brand px-3 py-1.5 text-xs font-bold text-white outline-offset-2 outline-brand hover:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-60";
export const field = "min-h-[34px] w-full min-w-0 rounded-[7px] border border-dashboard-frame bg-white px-3 py-1.5 text-xs text-ink outline-offset-2 outline-brand";
export const textLink = "break-all text-left font-bold text-brand underline decoration-transparent underline-offset-2 outline-brand hover:decoration-current";

export function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <label className="grid min-w-0 gap-1.5 text-xs font-bold text-dashboard-control">
      {label}
      {children}
    </label>
  );
}

export function CatalogNotice({ error, duplicate, permission, retry }: { error: unknown; duplicate?: string; permission?: string; retry?: () => void }) {
  const expired = isCatalogSessionExpired(error);
  return (
    <div role="alert" className="rounded-[7px] border border-danger/20 bg-danger-soft px-3 py-2 text-sm text-danger">
      <p>{describeCatalogError(error, duplicate, permission)}</p>
      {expired ? <Link href="/login" className="mt-2 inline-block font-bold underline">로그인 화면으로 이동</Link>
        : retry && <button type="button" className="mt-2 cursor-pointer font-bold underline" onClick={retry}>다시 시도</button>}
    </div>
  );
}

export function CatalogPagination({ label, page, hasNext, onPage }: {
  label: string;
  page: number;
  hasNext: boolean;
  onPage: (page: number) => void;
}) {
  if (page === 0 && !hasNext) return null;
  return (
    <nav aria-label={label} className="flex items-center gap-[7px] text-xs text-dashboard-menu">
      <button type="button" className={outlineButton} onClick={() => onPage(page - 1)} disabled={page === 0}>이전</button>
      <span aria-current="page" className="min-w-12 text-center">{page + 1} 페이지</span>
      <button type="button" className={outlineButton} onClick={() => onPage(page + 1)} disabled={!hasNext}>다음</button>
    </nav>
  );
}

const won = new Intl.NumberFormat("ko-KR", { style: "currency", currency: "KRW", maximumFractionDigits: 0 });

export function formatWon(value: string) {
  // 원 단위 금액 문자열을 부동소수점으로 변환하지 않는다.
  return won.format(BigInt(value));
}
