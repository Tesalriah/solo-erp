"use client";

import { useEffect, useRef, useState } from "react";

import type { Page } from "../catalog/api";
import { CatalogNotice, CatalogPagination, field, outlineButton, textLink } from "../catalog/controls";
import { getReservation, listReservations, type Reservation, type ReservationStatus } from "./api";

const permission = "담당 장소의 예약을 조회할 권한이 없습니다.";
const labels: Record<ReservationStatus, string> = {
  ACTIVE: "예약 중",
  CONFIRMED: "확정",
  CONSUMED: "소비 완료",
  RELEASED: "해제",
  EXPIRED: "만료",
};
const headings = ["예약 ID", "원거래 ID", "장소", "상태", "생성 시각", "만료 시각"];
const dates = new Intl.DateTimeFormat("ko-KR", {
  timeZone: "Asia/Seoul",
  dateStyle: "short",
  timeStyle: "medium",
});

function date(value: string | null) {
  return value ? dates.format(new Date(value)) : "—";
}

type Detail = { id: string; data?: Reservation; failure?: { cause: unknown } };

export function ReservationPanel({ locationCode }: { locationCode?: string }) {
  const [query, setQuery] = useState({ externalId: "", status: "", page: 0 });
  const [result, setResult] = useState<{ query: typeof query; data?: Page<Reservation>; failure?: { cause: unknown } }>();
  const [detail, setDetail] = useState<Detail>();
  const dialog = useRef<HTMLDialogElement>(null);
  const open = detail !== undefined;
  const detailId = detail?.id;

  // 탭을 닫거나 검색 조건을 바꾸면 이전 요청을 중단하여 늦게 도착한 응답이 화면을 바꾸지 않게 한다.
  useEffect(() => {
    const aborter = new AbortController();
    listReservations(query.externalId, query.status, query.page, aborter.signal)
      .then((data) => {
        if (!aborter.signal.aborted) setResult({ query, data });
      })
      .catch((cause: unknown) => {
        if (!aborter.signal.aborted) setResult({ query, failure: { cause } });
      });
    return () => aborter.abort();
  }, [query]);

  useEffect(() => {
    if (open) dialog.current?.showModal();
    else dialog.current?.close();
  }, [open]);

  useEffect(() => {
    if (!detailId) return;
    const aborter = new AbortController();
    getReservation(detailId, aborter.signal)
      .then((data) => {
        if (!aborter.signal.aborted) setDetail({ id: detailId, data });
      })
      .catch((cause: unknown) => {
        if (!aborter.signal.aborted) setDetail({ id: detailId, failure: { cause } });
      });
    return () => aborter.abort();
  }, [detailId]);

  const shown = result?.query === query ? result : undefined;
  const rows = shown?.data?.items ?? [];
  const record = detail?.data;

  return (
    <>
      <form className="mt-[14px] flex flex-wrap items-center gap-[7px]" role="search" aria-label="장소별 예약 검색"
        onSubmit={(event) => {
          event.preventDefault();
          const form = new FormData(event.currentTarget);
          setQuery({ externalId: String(form.get("externalId") ?? "").trim(),
            status: String(form.get("status") ?? ""), page: 0 });
        }}>
        <span className={outlineButton}>장소 {rows[0]?.locationId ?? locationCode ?? "담당 장소"}</span>
        <input type="search" name="externalId" className={field + " sm:w-[205px]"} aria-label="채널 원거래 ID"
          placeholder="채널 원거래 ID" maxLength={64} pattern={"[A-Za-z0-9_\\-]+"} />
        <select name="status" className={field + " sm:w-[140px]"} aria-label="예약 상태">
          <option value="">전체 상태</option>
          {Object.entries(labels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
        <button type="submit" className={outlineButton}>검색</button>
      </form>
      <section aria-labelledby="reservation-table-title" className="mt-[14px] min-w-0 overflow-hidden rounded-[9px] border border-outline bg-white">
        <h2 id="reservation-table-title" className="px-[14px] py-[13px] text-sm font-bold">장소별 예약</h2>
        {!shown ? <p role="status" className="border-t border-outline px-3 py-5 text-xs text-muted">예약을 불러오는 중…</p>
          : shown.failure ? <div className="p-3 pt-0"><CatalogNotice error={shown.failure.cause} permission={permission}
            retry={() => setQuery((previous) => ({ ...previous }))} /></div>
            : <div tabIndex={0} aria-label="장소별 예약 표" className="overflow-x-auto">
              <table className="w-full min-w-[730px] text-left text-xs leading-[17.4px]">
                <thead className="border-y border-dashboard-row bg-dashboard-table text-dashboard-menu">
                  <tr>{headings.map((heading) => <th key={heading} scope="col" className="px-[13px] py-[10px]">{heading}</th>)}</tr>
                </thead>
                <tbody>
                  {rows.map((reservation) => (
                    <tr key={reservation.reservationId} className="border-b border-dashboard-row last:border-0">
                      <th scope="row" className="px-[13px] py-[10px]"><button className={textLink + " text-left break-all"}
                        type="button" onClick={() => setDetail({ id: reservation.reservationId })}>{reservation.reservationId}</button></th>
                      {[reservation.externalTransactionId, reservation.locationId, labels[reservation.status],
                        date(reservation.createdAt), date(reservation.expiresAt)].map((value, index) =>
                        <td key={headings[index + 1]} className="px-[13px] py-[10px]">{value}</td>)}
                    </tr>
                  ))}
                  {!rows.length && <tr><td colSpan={headings.length} className="px-3 py-5 text-muted">조회된 예약이 없습니다.</td></tr>}
                </tbody>
              </table>
            </div>}
      </section>
      {shown?.data && <div className="mt-3 flex justify-end">
        <CatalogPagination label="장소별 예약 페이지" page={shown.data.page} hasNext={shown.data.hasNext}
          onPage={(page) => setQuery((previous) => ({ ...previous, page }))} />
      </div>}
      <dialog ref={dialog} aria-labelledby="reservation-dialog-title"
        onCancel={(event) => { event.preventDefault(); setDetail(undefined); }}
        className="fixed inset-0 m-auto max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-xl overflow-y-auto rounded-[10px] border border-outline bg-white p-5 text-ink shadow-lg backdrop:bg-ink/35">
        <header className="mb-4 flex items-center justify-between gap-2">
          <h2 id="reservation-dialog-title" className="text-lg font-bold">예약 상세</h2>
          <button type="button" className={outlineButton} onClick={() => setDetail(undefined)}>닫기</button>
        </header>
        {detail?.failure && <div className="mb-4"><CatalogNotice error={detail.failure.cause} permission={permission} /></div>}
        {detail && !record && !detail.failure && <p role="status" className="text-sm text-muted">예약을 불러오는 중…</p>}
        {record && <>
          <dl className="grid grid-cols-2 gap-3 rounded-[7px] border border-outline p-3 text-sm">
            {[["예약 ID", record.reservationId], ["예약 요청 ID", record.reservationRequestId],
              ["원거래 ID", record.externalTransactionId], ["장소", record.locationId], ["상태", labels[record.status]],
              ["생성 시각", date(record.createdAt)], ["만료 시각", date(record.expiresAt)]].map(([label, value]) => (
              <div key={label}><dt className="text-xs text-muted">{label}</dt><dd className="break-words">{value}</dd></div>
            ))}
          </dl>
          <table className="mt-4 w-full border-collapse text-sm">
            <caption className="mb-2 text-left font-bold">예약 품목</caption>
            <thead><tr className="border-y border-outline text-left text-xs text-muted">
              <th scope="col" className="py-2">SKU</th><th scope="col" className="py-2 text-right">예약 수량</th>
            </tr></thead>
            <tbody>
              {record.items.map((item) => <tr key={item.skuId} className="border-b border-outline">
                <th scope="row" className="py-2 text-left font-normal">{item.skuId}</th>
                <td className="py-2 text-right">{item.quantity}</td>
              </tr>)}
              {!record.items.length && <tr><td colSpan={2} className="py-2 text-muted">조회된 품목이 없습니다.</td></tr>}
            </tbody>
          </table>
        </>}
      </dialog>
    </>
  );
}
