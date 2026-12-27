"use client";

import { useEffect, useState, type FormEvent } from "react";
import { pos, PosError, stockFor, type ProductPage, type Session, type Sku, type Stock } from "./pos-api";
import { SalePanel } from "./sale-panel";

type Filter = "q" | "barcode";
type Search = { filter: Filter; term: string; page: number };
type Row = Sku & { name: string; stock: Stock | null };
const won = new Intl.NumberFormat("ko-KR", { style: "currency", currency: "KRW" });
const quantity = new Intl.NumberFormat("ko-KR");

export function Catalog({ session, onAccessError }: { session: Session; onAccessError: (error: unknown) => void }) {
  const location = session.locationId;
  const [filter, setFilter] = useState<Filter>("q");
  const [term, setTerm] = useState("");
  const [search, setSearch] = useState<Search>({ filter: "q", term: "", page: 0 });
  const [result, setResult] = useState<{ search: Search; rows: Row[]; hasNext: boolean }>();
  const [selection, setSelection] = useState<string>();
  const [failure, setFailure] = useState<Search>();
  const ready = result?.search === search ? result : undefined;
  const failed = failure === search;
  const selected = ready?.rows.find((row) => row.skuId === selection);

  useEffect(() => {
    const request = new AbortController();
    const { signal } = request;

    async function load() {
      const query = new URLSearchParams({ page: String(search.page), size: "8" });
      if (search.term) query.set(search.filter, search.term);
      try {
        const products = await pos<ProductPage>("products?" + query, { signal });
        const variants = products.items.flatMap((product) => product.skus
          .filter((sku) => search.filter !== "barcode" || !search.term || sku.barcode === search.term)
          .map((sku) => ({ ...sku, name: product.name })));
        const rows: Row[] = [];
        // SKU별 조회를 네 건씩 묶어 서버 요청을 제한하고, 검색이 바뀌면 이전 페이지 요청을 취소한다.
        for (let offset = 0; offset < variants.length && !signal.aborted; offset += 4) {
          const batch = variants.slice(offset, offset + 4);
          rows.push(...await Promise.all(batch.map(async (sku) => ({ ...sku, stock: await stockFor(sku.skuId, signal) }))));
        }
        if (!signal.aborted) setResult({ search, rows, hasNext: products.hasNext });
      } catch (error) {
        if (signal.aborted) return;
        setFailure(search);
        onAccessError(error);
      }
    }

    void load();
    return () => request.abort();
  }, [search, onAccessError]);

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setSelection(undefined);
    setSearch({ filter, term: term.trim(), page: 0 });
  }

  function changePage(page: number) {
    setSelection(undefined);
    setSearch({ ...search, page });
  }

  return (
    <main className="mx-auto max-w-[1140px] px-6 py-7">
      <h1 className="text-[26px] font-bold">매장 판매</h1>
      <p className="mt-1 text-sm text-muted">상품 가격과 내 매장 가용재고를 확인합니다.</p>
      <form className="my-4 flex flex-wrap items-center gap-2" onSubmit={submit}>
        <select aria-label="검색 기준" className="pos-input" value={filter} onChange={(event) => {
          setFilter(event.target.value === "barcode" ? "barcode" : "q");
          setTerm("");
        }}>
          <option value="q">상품명 / SKU</option>
          <option value="barcode">바코드</option>
        </select>
        <input aria-label={filter === "barcode" ? "바코드" : "상품명 또는 SKU"} className="pos-input min-w-36 max-w-md flex-1"
          type="search" maxLength={filter === "barcode" ? 64 : 100} value={term}
          onChange={(event) => setTerm(event.target.value)}
          placeholder={filter === "barcode" ? "바코드 입력" : "상품명 또는 SKU 입력"} />
        <button className="pos-button">검색</button>
      </form>
      <div className="grid items-start gap-4 md:grid-cols-[minmax(0,7fr)_minmax(0,3fr)]">
        <section className="overflow-hidden rounded-lg border border-outline bg-white">
          <h2 className="px-4 py-3 text-sm font-bold">검색 결과</h2>
          {failed ? (
            <div className="border-t border-outline p-4 text-sm" role="alert">
              상품을 조회하지 못했습니다.
              <button className="pos-button ml-3" onClick={() => setSearch({ ...search })}>다시 조회</button>
            </div>
          ) : !ready ? (
            <p className="border-t border-outline p-4 text-sm text-muted" role="status">상품과 재고를 확인하고 있습니다.</p>
          ) : (
            <>
              <table className="w-full text-left text-sm">
                <thead className="bg-[#f1f4f9] text-muted">
                  <tr><th scope="col" className="px-4 py-2">상품 / SKU</th>
                    <th scope="col" className="px-3 py-2 text-right">가용</th>
                    <th scope="col" className="px-4 py-2 text-right">단가</th></tr>
                </thead>
                <tbody>
                  {ready.rows.length === 0 && <tr><td colSpan={3} className="p-4 text-muted">조회된 상품이 없습니다.</td></tr>}
                  {ready.rows.map((row) => (
                    <tr className={"border-t border-[#e6ebf2] " + (row.skuId === selection ? "bg-brand-soft" : "hover:bg-canvas")} key={row.skuId}>
                      <td className="px-4 py-2">
                        <button className="cursor-pointer text-left font-semibold hover:underline focus-visible:outline-brand"
                          type="button" aria-pressed={row.skuId === selection} onClick={() => setSelection(row.skuId)}>
                          {row.name}<span className="block break-all text-xs font-normal text-muted">{row.skuId}</span>
                        </button>
                      </td>
                      <td className="px-3 py-2 text-right tabular-nums">{row.stock ? quantity.format(row.stock.availableQuantity) : "미등록"}</td>
                      <td className="px-4 py-2 text-right tabular-nums">{won.format(BigInt(row.basePrice))}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {(search.page > 0 || ready.hasNext) && (
                <nav aria-label="검색 결과 페이지" className="flex items-center justify-between gap-3 border-t border-outline px-4 py-2 text-sm">
                  <button className="pos-button" disabled={search.page === 0} onClick={() => changePage(search.page - 1)}>이전</button>
                  <span>{search.page + 1}페이지</span>
                  <button className="pos-button" disabled={!ready.hasNext} onClick={() => changePage(search.page + 1)}>다음</button>
                </nav>
              )}
            </>
          )}
        </section>
        <aside className="rounded-lg border border-outline bg-white p-4 md:col-start-1 md:row-start-2">
          <h2 className="mb-3 text-sm font-bold">선택한 SKU</h2>
          {selected ? (
            <div aria-live="polite">
              <p className="font-semibold">{selected.name}</p>
              <p className="mb-3 break-all text-xs text-muted">{selected.skuId} · {selected.color} / {selected.size}</p>
              <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-2 border-t border-outline py-3 text-sm">
                <dt className="text-muted">매장</dt><dd className="break-all text-right">{location}</dd>
                <dt className="text-muted">가용재고</dt><dd className="text-right">{selected.stock ? quantity.format(selected.stock.availableQuantity) + "개" : "미등록"}</dd>
                <dt className="text-muted">예약 상태</dt><dd className="text-right">{selected.stock ? (selected.stock.reservationAvailable ? "가능" : "불가") : "확인 불가"}</dd>
                <dt className="text-muted">단가</dt><dd className="text-right font-semibold">{won.format(BigInt(selected.basePrice))}</dd>
              </dl>
              <button className="pos-button w-full" onClick={() => setSearch({ ...search })}>재고 다시 조회</button>
            </div>
          ) : <p className="text-sm text-muted">검색 결과에서 상품을 선택하세요.</p>}
        </aside>
        <SalePanel session={session} selected={selected} onAccessError={onAccessError} onReset={() => setSearch({ ...search })} />
      </div>
    </main>
  );
}
