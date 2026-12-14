"use client";

import { useEffect, useState } from "react";

import { listReferencePage, type Page, type Reference } from "./api";
import { CatalogNotice, CatalogPagination, field, outlineButton, textLink } from "./controls";

type Result = { key: string; page: Page<Reference> } | { key: string; error: unknown };

export function Suppliers({ version, onOpen }: { version: number; onOpen: (id: string) => void }) {
  const [draft, setDraft] = useState("");
  const [q, setQuery] = useState("");
  const [page, setPage] = useState(0);
  const [retry, setRetry] = useState(0);
  const [result, setResult] = useState<Result>();
  const key = JSON.stringify([q, page, version, retry]);

  useEffect(() => {
    // 검색어가 바뀌거나 탭을 떠나면 이전 조회를 중단해 뒤늦은 응답을 무시한다.
    const controller = new AbortController();
    listReferencePage("suppliers", { q, page, size: 20 }, controller.signal).then((data) => {
      if (!controller.signal.aborted) setResult({ key, page: data });
    }).catch((error: unknown) => {
      if (!controller.signal.aborted) setResult({ key, error });
    });
    return () => controller.abort();
  }, [q, page, key]);

  const current = result?.key === key ? result : undefined;

  return (
    <>
      <form className="mt-[14px] flex flex-wrap items-center gap-[7px]" role="search" aria-label="등록 거래처 검색"
        onSubmit={(event) => { event.preventDefault(); setQuery(draft.trim()); setPage(0); }}>
        <input type="search" className={field + " sm:w-[185px]"} aria-label="거래처 이름·코드"
          placeholder="거래처 이름·코드" maxLength={100} value={draft} onChange={(event) => setDraft(event.target.value)} />
        <button type="submit" className={outlineButton}>검색</button>
        <button type="button" className={outlineButton} onClick={() => { setDraft(""); setQuery(""); setPage(0); }}>초기화</button>
      </form>
      <section aria-labelledby="catalog-suppliers-title" className="mt-[14px] overflow-hidden rounded-[9px] border border-outline bg-white">
        <h2 id="catalog-suppliers-title" className="px-[14px] py-[13px] text-sm leading-[18.2px] font-bold">등록 거래처</h2>
        {!current ? <p role="status" className="border-t border-outline px-[13px] py-5 text-xs text-muted">거래처를 불러오는 중…</p>
          : "error" in current ? <div className="p-3 pt-0"><CatalogNotice error={current.error}
            retry={() => setRetry((previous) => previous + 1)} /></div>
            : (
              <table className="w-full table-fixed text-left text-xs leading-[17.4px]">
                <colgroup><col className="w-[48%]" /><col className="w-[33%]" /><col className="w-[19%]" /></colgroup>
                <thead className="border-y border-dashboard-row bg-dashboard-table text-dashboard-menu">
                  <tr>
                    <th scope="col" className="px-[13px] py-[10px]">거래처 이름</th>
                    <th scope="col" className="px-[13px] py-[10px]">거래처 코드</th>
                    <th scope="col" className="px-[13px] py-[10px]">상태</th>
                  </tr>
                </thead>
                <tbody>
                  {current.page.items.map((supplier) => (
                    <tr key={supplier.id} className="border-b border-dashboard-row last:border-0">
                      <th scope="row" className="px-[13px] py-[10px]">
                        <button type="button" className={textLink} onClick={() => onOpen(supplier.id)}>{supplier.name}</button>
                      </th>
                      <td className="px-[13px] py-[10px] break-all">{supplier.code}</td>
                      <td className="px-[13px] py-[10px] whitespace-nowrap">{supplier.active ? "활성" : "비활성"}</td>
                    </tr>
                  ))}
                  {!current.page.items.length && <tr><td colSpan={3} className="px-[13px] py-5 text-muted">
                    {q ? "조건에 맞는 거래처가 없습니다." : "등록된 거래처가 없습니다."}
                  </td></tr>}
                </tbody>
              </table>
            )}
      </section>
      {current && "page" in current && (
        <div className="mt-3 flex justify-end">
          <CatalogPagination label="등록 거래처 페이지" page={current.page.page} hasNext={current.page.hasNext} onPage={setPage} />
        </div>
      )}
    </>
  );
}
