"use client";

import { useEffect, useState } from "react";

import type { Page } from "../catalog/api";
import { CatalogNotice, CatalogPagination, field, outlineButton } from "../catalog/controls";
import { listStockHistory, type StockHistory, type StockHistoryFilter } from "./api";
import { inventoryDate } from "./format";

const permission = "담당 장소의 재고 변경 이력을 조회할 권한이 없습니다.";
const titles = ["변경 시각", "SKU", "변경 내용", "참조 ID", "정상 보유", "예약", "불량"];
const events: Record<string, string> = {
  RESERVATION_CREATE: "예약 생성",
  RESERVATION_RELEASED: "예약 해제",
  RESERVATION_EXPIRED: "예약 만료",
  POS_SALE_CONSUMED: "POS 판매 확정",
  SHOP_SHIPMENT_CONSUMED: "Shop 주문 출고",
};
const publicCode = "[A-Za-z0-9_\\-]+";

export function HistoryPanel({ locationCode, initialSku }: { locationCode?: string; initialSku: string }) {
  const [query, setQuery] = useState<StockHistoryFilter>({ sku: initialSku, reference: "", from: "", to: "", page: 0 });
  const [result, setResult] = useState<{ query: StockHistoryFilter; data?: Page<StockHistory>; failure?: { cause: unknown } }>();
  const [periodError, setPeriodError] = useState(false);

  // 필터나 페이지가 바뀌면 이전 요청을 중단해 뒤늦은 응답이 새 검색 결과를 덮지 않게 한다.
  useEffect(() => {
    const aborter = new AbortController();
    listStockHistory(query, aborter.signal)
      .then((data) => {
        if (!aborter.signal.aborted) setResult({ query, data });
      })
      .catch((cause: unknown) => {
        if (!aborter.signal.aborted) setResult({ query, failure: { cause } });
      });
    return () => aborter.abort();
  }, [query]);

  const shown = result?.query === query ? result : undefined;
  const rows = shown?.data?.items ?? [];

  return (
    <>
      <form className="mt-[14px] flex flex-wrap items-end gap-[7px]" role="search" aria-label="재고 변경 이력 검색"
        onSubmit={(event) => {
          event.preventDefault();
          const form = new FormData(event.currentTarget);
          const from = String(form.get("from") ?? "");
          const to = String(form.get("to") ?? "");
          const invalid = !!from && !!to && from > to;
          setPeriodError(invalid);
          if (!invalid) {
            setQuery({ sku: String(form.get("sku") ?? "").trim(), reference: String(form.get("reference") ?? "").trim(),
              from, to, page: 0 });
          }
        }}>
        <span className={outlineButton}>장소 {rows[0]?.locationId ?? locationCode ?? "담당 장소"}</span>
        <input type="search" name="sku" aria-label="SKU 코드" placeholder="SKU 코드"
          defaultValue={initialSku} className={field + " sm:w-[138px]"} maxLength={64} pattern={publicCode} />
        <input type="search" name="reference" aria-label="변경 참조 ID" placeholder="변경 참조 ID"
          className={field + " sm:w-[166px]"} maxLength={64} pattern={publicCode} />
        <label className="grid min-w-0 gap-1 text-xs font-bold text-dashboard-control">시작일
          <input type="date" name="from" min="1000-01-02" max="9999-12-31" className={field} />
        </label>
        <label className="grid min-w-0 gap-1 text-xs font-bold text-dashboard-control">종료일
          <input type="date" name="to" min="1000-01-02" max="9999-12-31" className={field} />
        </label>
        <button type="submit" className={outlineButton}>검색</button>
      </form>
      {periodError && <p role="alert" className="mt-2 text-sm text-danger">시작일을 종료일 이전으로 선택해 주세요.</p>}
      <section aria-labelledby="stock-history-title" className="mt-[14px] min-w-0 overflow-hidden rounded-[9px] border border-outline bg-white">
        <h2 id="stock-history-title" className="px-[14px] py-[13px] text-sm font-bold">장소별 재고 변경 이력</h2>
        {!shown ? <p role="status" className="border-t border-outline px-3 py-5 text-xs text-muted">변경 이력을 불러오는 중…</p>
          : shown.failure ? <div className="p-3 pt-0"><CatalogNotice error={shown.failure.cause} permission={permission}
            retry={() => setQuery((value) => ({ ...value }))} /></div>
            : <div tabIndex={0} aria-label="재고 변경 이력 표" className="overflow-x-auto">
              <table className="w-full min-w-[790px] text-left text-xs leading-[17.4px]">
                <thead className="border-y border-dashboard-row bg-dashboard-table text-dashboard-menu">
                  <tr>{titles.map((title) => <th key={title} scope="col" className="px-[13px] py-[10px]">{title}</th>)}</tr>
                </thead>
                <tbody>
                  {rows.map((row) => (
                    <tr key={row.eventId} className="border-b border-dashboard-row last:border-0">
                      <td className="px-[13px] py-[10px]">{inventoryDate(row.occurredAt)}</td>
                      <th scope="row" className="px-[13px] py-[10px]">{row.skuId}</th>
                      <td className="px-[13px] py-[10px]">{events[row.eventType] ?? row.eventType}</td>
                      <td className="px-[13px] py-[10px] break-all">{row.referenceId}</td>
                      {(["onHand", "reserved", "defective"] as const).map((amount) => (
                        <td key={amount} className="px-[13px] py-[10px] whitespace-nowrap">
                          {row.before[amount]} → {row.after[amount]}
                        </td>
                      ))}
                    </tr>
                  ))}
                  {!rows.length && <tr><td colSpan={titles.length} className="px-3 py-5 text-muted">조회된 변경 이력이 없습니다.</td></tr>}
                </tbody>
              </table>
            </div>}
      </section>
      {shown?.data && <div className="mt-3 flex justify-end">
        <CatalogPagination label="재고 변경 이력 페이지" page={shown.data.page} hasNext={shown.data.hasNext}
          onPage={(page) => setQuery((value) => ({ ...value, page }))} />
      </div>}
    </>
  );
}
