"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";

import type { Page } from "../catalog/api";
import { CatalogNotice, CatalogPagination, Field, field, outlineButton, primaryButton, selectedButton, textLink } from "../catalog/controls";
import { getStock, listStock, setSafetyStock, type Stock } from "./api";
import { HistoryPanel } from "./history-panel";
import { ReservationPanel } from "./reservation-panel";

type View = { kind: "load"; stock: Stock; edit: boolean } | { kind: "detail" | "edit"; stock: Stock };
const permission = "담당 장소의 재고를 조회하거나 변경할 권한이 없습니다.";
const headings = ["SKU", "장소", "정상 보유", "예약", "가용", "불량", "상태"];

function status(stock: Stock) {
  if (stock.reservationOnHold) return "예약 보류";
  if (stock.availableQuantity < stock.safetyStockQuantity) return "안전재고 미달";
  return stock.availableQuantity === 0 ? "품절" : "정상";
}

export function InventoryWorkspace({ locationCode }: { locationCode?: string }) {
  const [tab, setTab] = useState<"stock" | "reservations" | "history">("stock");
  const [historySku, setHistorySku] = useState("");
  const [query, setQuery] = useState({ sku: "", low: false, page: 0, revision: 0 });
  const [draft, setDraft] = useState("");
  const [result, setResult] = useState<{ query: typeof query; data?: Page<Stock>; failure?: { cause: unknown } }>();
  const [selected, setSelected] = useState<Stock>();
  const [view, setView] = useState<View | null>(null);
  const [failure, setFailure] = useState<{ cause: unknown }>();
  const [saved, setSaved] = useState(false);
  const [pending, setPending] = useState(false);
  const dialog = useRef<HTMLDialogElement>(null);
  const saving = useRef(false);
  const open = view !== null;

  useEffect(() => {
    const aborter = new AbortController();
    listStock(query.sku, query.low, query.page, aborter.signal).then((data) => {
      if (!aborter.signal.aborted) setResult({ query, data });
    }).catch((cause) => {
      if (!aborter.signal.aborted) setResult({ query, failure: { cause } });
    });
    return () => aborter.abort();
  }, [query]);

  useEffect(() => {
    if (open) dialog.current?.showModal();
    else dialog.current?.close();
  }, [open]);

  useEffect(() => {
    if (view?.kind !== "load") return;
    const aborter = new AbortController();
    getStock(view.stock, aborter.signal).then((stock) => {
      if (!aborter.signal.aborted) setView({ kind: view.edit ? "edit" : "detail", stock });
    }).catch((cause) => {
      if (!aborter.signal.aborted) setFailure({ cause });
    });
    return () => aborter.abort();
  }, [view]);

  const shown = result?.query === query ? result : undefined;
  const rows = shown?.data?.items ?? [];
  const target = rows.find((stock) => selected?.skuId === stock.skuId && selected.locationId === stock.locationId) ?? rows[0];
  const detail = view?.kind === "detail" ? view.stock : undefined;
  const editing = view?.kind === "edit" ? view.stock : undefined;

  function change(next: View | null) {
    if (saving.current) return;
    setFailure(undefined);
    setView(next);
  }

  function select(stock: Stock, edit: boolean) {
    setSaved(false);
    setSelected(stock);
    change({ kind: "load", stock, edit });
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!editing || saving.current) return;
    const count = Number(new FormData(event.currentTarget).get("safetyStockQuantity"));
    saving.current = true;
    setPending(true);
    setFailure(undefined);
    try {
      const updated = await setSafetyStock(editing, count);
      setView({ kind: "detail", stock: updated });
      setQuery((previous) => ({ ...previous, revision: previous.revision + 1 }));
      setSaved(true);
    } catch (cause) {
      setFailure({ cause });
    } finally {
      saving.current = false;
      setPending(false);
    }
  }

  return (
    <main className="min-w-0 px-4 pt-[27px] pb-10 sm:px-[25px]">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-[26px] leading-[33.8px] font-bold tracking-[-0.045em]">재고 · 예약 · 이력</h1>
          <p className="mt-1 text-xs text-muted">{{ stock: "SKU와 장소별 재고", reservations: "담당 장소의 채널 예약", history: "담당 장소의 재고 수량 변경" }[tab]}</p>
        </div>
        {tab === "stock" && <button type="button" className={primaryButton} disabled={!target}
          onClick={() => { if (target) select(target, true); }}>안전재고 설정</button>}
      </div>
      <div role="group" aria-label="재고 관리 보기" className="mt-[17px] flex flex-wrap gap-[7px]">
        <button type="button" className={tab === "stock" ? selectedButton : outlineButton}
          aria-pressed={tab === "stock"} onClick={() => setTab("stock")}>재고</button>
        <button type="button" className={tab === "reservations" ? selectedButton : outlineButton}
          aria-pressed={tab === "reservations"} onClick={() => setTab("reservations")}>예약</button>
        <button type="button" className={tab === "history" ? selectedButton : outlineButton}
          aria-pressed={tab === "history"} onClick={() => { setHistorySku(""); setTab("history"); }}>변경 이력</button>
      </div>
      {tab === "reservations" && <ReservationPanel locationCode={locationCode} />}
      {tab === "history" && <HistoryPanel key={historySku} locationCode={locationCode} initialSku={historySku} />}
      {tab === "stock" && (
        <>
          {saved && <p role="status" className="mt-3 text-sm font-bold text-dashboard-active-text">안전재고를 저장했습니다.</p>}
          <form className="mt-[14px] flex flex-wrap items-center gap-[7px]" role="search" aria-label="장소별 재고 검색"
            onSubmit={(event) => {
              event.preventDefault();
              setQuery((q) => ({ ...q, sku: draft.trim(), page: 0 }));
            }}>
            <span className={outlineButton}>장소 {rows[0]?.locationId ?? locationCode ?? "담당 장소"}</span>
            <input type="search" className={field + " sm:w-[170px]"} aria-label="SKU 코드" placeholder="SKU 코드"
              maxLength={64} pattern={"[A-Za-z0-9_\\-]+"} value={draft} onChange={(event) => setDraft(event.target.value)} />
            <label className={outlineButton + " gap-2"}><input type="checkbox" checked={query.low}
              onChange={(event) => setQuery((q) => ({ ...q, low: event.target.checked, page: 0 }))} />안전재고 미달</label>
            <button type="submit" className={outlineButton}>검색</button>
          </form>
          <section aria-labelledby="inventory-table-title" className="mt-[14px] min-w-0 overflow-hidden rounded-[9px] border border-outline bg-white">
            <h2 id="inventory-table-title" className="px-[14px] py-[13px] text-sm font-bold">장소별 재고</h2>
            {!shown ? <p role="status" className="border-t border-outline px-3 py-5 text-xs text-muted">재고를 불러오는 중…</p>
              : shown.failure ? <div className="p-3 pt-0"><CatalogNotice error={shown.failure.cause} permission={permission}
                retry={() => setQuery((q) => ({ ...q, revision: q.revision + 1 }))} /></div>
                : <div tabIndex={0} aria-label="장소별 재고 표" className="overflow-x-auto">
                  <table className="w-full min-w-[670px] text-left text-xs leading-[17.4px]">
                    <thead className="border-y border-dashboard-row bg-dashboard-table text-dashboard-menu">
                      <tr>{headings.map((heading) => <th key={heading} scope="col" className="px-[13px] py-[10px]">{heading}</th>)}</tr>
                    </thead>
                    <tbody>
                      {rows.map((stock) => <tr key={stock.locationId + "/" + stock.skuId} className="border-b border-dashboard-row last:border-0">
                        <th scope="row" className="px-[13px] py-[10px]"><button className={textLink}
                          type="button" onClick={() => select(stock, false)}>{stock.skuId}</button></th>
                        {[stock.locationId, stock.onHandQuantity, stock.reservedQuantity, stock.availableQuantity, stock.defectiveQuantity].map((value, index) =>
                          <td key={index} className="px-[13px] py-[10px]">{value}</td>)}
                        <td className="px-[13px] py-[10px]"><span className={stock.reservationOnHold ? "rounded bg-dashboard-warning-soft px-1.5 py-0.5 text-dashboard-warning" : ""}>{status(stock)}</span></td>
                      </tr>)}
                      {!rows.length && <tr><td colSpan={7} className="px-3 py-5 text-muted">조회된 재고가 없습니다.</td></tr>}
                    </tbody>
                  </table>
                </div>}
          </section>
          {shown?.data && <div className="mt-3 flex justify-end"><CatalogPagination label="장소별 재고 페이지"
            page={shown.data.page} hasNext={shown.data.hasNext} onPage={(page) => setQuery((q) => ({ ...q, page }))} /></div>}

          <button type="button" className={primaryButton + " mt-3"} disabled={!target}
            onClick={() => { if (target) { setHistorySku(target.skuId); setTab("history"); } }}>원거래 이력 조회</button>

          <dialog ref={dialog} aria-labelledby="stock-dialog-title" onCancel={(event) => { event.preventDefault(); change(null); }}
            className="fixed inset-0 m-auto max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-xl overflow-y-auto rounded-[10px] border border-outline bg-white p-5 text-ink shadow-lg backdrop:bg-ink/35">
            <header className="mb-4 flex items-center justify-between gap-2">
              <h2 id="stock-dialog-title" className="text-lg font-bold">{editing ? "안전재고 설정" : "재고 상세"}</h2>
              <button type="button" disabled={pending} className={outlineButton} onClick={() => change(null)}>닫기</button>
            </header>
            {failure && <div className="mb-4"><CatalogNotice error={failure.cause} permission={permission} /></div>}
            {view?.kind === "load" && !failure && <p role="status" className="text-sm text-muted">재고를 불러오는 중…</p>}
            {detail && <>
              <dl className="grid grid-cols-2 gap-3 rounded-[7px] border border-outline p-3 text-sm">
                {[[ "SKU", detail.skuId ], [ "장소", detail.locationId ], [ "정상 보유", detail.onHandQuantity ],
                  [ "예약", detail.reservedQuantity ], [ "가용", detail.availableQuantity ], [ "불량", detail.defectiveQuantity ],
                  [ "안전재고", detail.safetyStockQuantity ], [ "상태", status(detail) ]].map(([label, value]) => (
                  <div key={label}><dt className="text-xs text-muted">{label}</dt><dd className="break-words">{value}</dd></div>
                ))}
              </dl>
              <div className="mt-4 flex justify-end"><button type="button" className={primaryButton}
                onClick={() => change({ kind: "edit", stock: detail })}>안전재고 설정</button></div>
            </>}
            {editing && <form className="grid gap-4" onSubmit={(event) => void save(event)}>
              <p className="text-sm break-words text-muted">{editing.locationId} · {editing.skuId}</p>
              <Field label="안전재고 수량"><input type="number" name="safetyStockQuantity" min={0} max={2147483647}
                step={1} required defaultValue={editing.safetyStockQuantity} className={field} /></Field>
              <div className="flex justify-end gap-2">
                <button type="button" className={outlineButton} disabled={pending} onClick={() => change({ kind: "detail", stock: editing })}>취소</button>
                <button type="submit" className={primaryButton} disabled={pending}>{pending ? "저장 중…" : "저장"}</button>
              </div>
            </form>}
          </dialog>
        </>
      )}
    </main>
  );
}
