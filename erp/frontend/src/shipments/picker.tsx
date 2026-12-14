"use client";

import { useEffect, useRef, useState } from "react";

import type { Page } from "../catalog/api";
import { CatalogNotice, CatalogPagination, outlineButton, textLink } from "../catalog/controls";
import { listReservations, type Reservation } from "../inventory/api";
import { inventoryDate } from "../inventory/format";
import { listShipments, type Shipment } from "./api";

export type ShipmentSelection = { kind: "pending" | "completed"; id: string };

export function ShipmentPicker({ kind, order, onSelect, onClose }: {
  kind: ShipmentSelection["kind"];
  order: string;
  onSelect: (selection: ShipmentSelection) => void;
  onClose: () => void;
}) {
  const [query, setQuery] = useState({ page: 0 });
  const [result, setResult] = useState<{
    query: typeof query;
    data?: Page<Reservation | Shipment>;
    failure?: { cause: unknown };
  }>();
  const dialog = useRef<HTMLDialogElement>(null);
  const pending = kind === "pending";

  useEffect(() => { dialog.current?.showModal(); }, []);

  // 결제 확정 예약만 후보에 넣고, 출고 결과는 별도 원장에서 최신순으로 읽는다.
  useEffect(() => {
    const aborter = new AbortController();
    const request = pending ? listReservations(order, "CONFIRMED", query.page, aborter.signal)
      : listShipments(query.page, aborter.signal);
    request.then((data) => {
      if (!aborter.signal.aborted) setResult({ query, data });
    }).catch((cause: unknown) => {
      if (!aborter.signal.aborted) setResult({ query, failure: { cause } });
    });
    return () => aborter.abort();
  }, [order, pending, query]);

  const shown = result?.query === query ? result : undefined;
  const rows = shown?.data?.items ?? [];
  const title = pending ? "출고 대상 조회" : "출고 결과 조회";

  return (
    <dialog ref={dialog} aria-labelledby="shipment-picker-title"
      onCancel={(event) => { event.preventDefault(); onClose(); }}
      className="fixed inset-0 m-auto max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-2xl overflow-y-auto rounded-[10px] border border-outline bg-white p-5 text-ink shadow-lg backdrop:bg-ink/35">
      <header className="mb-4 flex items-center justify-between gap-2">
        <h2 id="shipment-picker-title" className="text-lg font-bold">{title}</h2>
        <button type="button" className={outlineButton} onClick={onClose}>닫기</button>
      </header>
      {!shown ? <p role="status" className="text-sm text-muted">주문을 불러오는 중…</p>
        : shown.failure ? <CatalogNotice error={shown.failure.cause} permission="담당 장소의 출고를 조회할 권한이 없습니다."
          retry={() => setQuery((value) => ({ ...value }))} />
          : <div tabIndex={0} aria-label={title + " 표"} className="overflow-x-auto rounded-[7px] border border-outline">
            <table className="w-full min-w-[445px] text-left text-xs">
              <thead className="border-b border-dashboard-row bg-dashboard-table">
                <tr>
                  <th scope="col" className="px-3 py-2">주문 번호</th>
                  <th scope="col" className="px-3 py-2">장소</th>
                  <th scope="col" className="px-3 py-2">{pending ? "예약 생성 시각" : "출고 시각"}</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => {
                  const completed = "shipmentId" in row;
                  const id = completed ? row.shipmentId : row.reservationId;
                  return (
                    <tr key={id} className="border-b border-dashboard-row last:border-0">
                      <th scope="row" className="px-3 py-2"><button type="button" className={textLink}
                        onClick={() => onSelect({ kind, id })}>{row.externalTransactionId}</button></th>
                      <td className="px-3 py-2">{row.locationId}</td>
                      <td className="px-3 py-2">{inventoryDate(completed ? row.shippedAt : row.createdAt)}</td>
                    </tr>
                  );
                })}
                {!rows.length && <tr><td colSpan={3} className="p-4 text-muted">
                  {pending ? "결제 확정된 출고 대상이 없습니다." : "조회된 출고 결과가 없습니다."}
                </td></tr>}
              </tbody>
            </table>
          </div>}
      {shown?.data && <div className="mt-3 flex justify-end">
        <CatalogPagination label={title + " 페이지"} page={shown.data.page} hasNext={shown.data.hasNext}
          onPage={(page) => setQuery({ page })} />
      </div>}
    </dialog>
  );
}
