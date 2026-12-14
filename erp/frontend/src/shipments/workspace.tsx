"use client";

import { useEffect, useRef, useState } from "react";

import { CatalogNotice, field, outlineButton, primaryButton } from "../catalog/controls";
import { getReservation, type Reservation } from "../inventory/api";
import { inventoryDate } from "../inventory/format";
import { confirmShipment, getShipment, type Shipment } from "./api";
import { ShipmentPicker, type ShipmentSelection } from "./picker";

const permission = "담당 장소의 출고를 조회하거나 확정할 권한이 없습니다.";
const conflict = "예약 상태 또는 수량이 바뀌었습니다. 출고 대상과 결과를 다시 조회해 주세요.";

export function ShipmentWorkspace({ locationCode }: { locationCode?: string }) {
  const [picker, setPicker] = useState<{ kind: ShipmentSelection["kind"]; order: string }>();
  const [selection, setSelection] = useState<ShipmentSelection & { receipt?: Shipment }>();
  const [result, setResult] = useState<{ selection: ShipmentSelection; data?: Reservation | Shipment; error?: { cause: unknown } }>();
  const [modal, setModal] = useState<"detail" | "confirm">();
  const [failure, setFailure] = useState<{ cause: unknown }>();
  const [pending, setPending] = useState(false);
  const [success, setSuccess] = useState(false);
  const saving = useRef(false);
  const keys = useRef(new Map<string, string>());
  const dialog = useRef<HTMLDialogElement>(null);
  const dialogOpen = modal !== undefined;

  useEffect(() => {
    if (!selection || selection.receipt) return;
    const aborter = new AbortController();
    const request = selection.kind === "pending" ? getReservation(selection.id, aborter.signal)
      : getShipment(selection.id, aborter.signal);
    request.then((data) => {
      if (!aborter.signal.aborted) setResult({ selection, data });
    }).catch((cause: unknown) => {
      if (!aborter.signal.aborted) setResult({ selection, error: { cause } });
    });
    return () => aborter.abort();
  }, [selection]);

  useEffect(() => {
    if (dialogOpen) dialog.current?.showModal();
    else dialog.current?.close();
  }, [dialogOpen]);

  const shown = result?.selection === selection ? result : undefined;
  const order = shown?.data;
  const shipment = order && "shipmentId" in order ? order : undefined;
  const eligible = order && "status" in order && order.status === "CONFIRMED";
  const orderStatus = shipment ? "출고 완료" : eligible ? "결제 확정" : "출고 불가";

  function closeModal() {
    if (saving.current) return;
    setFailure(undefined);
    setModal(undefined);
  }

  async function ship() {
    if (!order || !eligible || saving.current) return;

    // 응답 유실 후 다시 눌러도 같은 예약과 같은 멱등 키로 결과를 복원한다.
    const key = keys.current.get(order.reservationId) ??
      Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, "0")).join("");
    keys.current.set(order.reservationId, key);
    saving.current = true;
    setPending(true);
    setFailure(undefined);
    try {
      const record = await confirmShipment(order.reservationId, key);
      const next = { kind: "completed" as const, id: record.shipmentId, receipt: record };
      setSelection(next);
      setResult({ selection: next, data: record });
      setSuccess(true);
      setModal(undefined);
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
          <h1 className="text-[26px] leading-[33.8px] font-bold tracking-[-0.045em]">온라인 출고</h1>
          <p className="mt-1 text-xs text-muted">{order?.externalTransactionId ?? "결제 확정 주문"} · {order?.locationId ?? locationCode ?? "담당 장소"}</p>
        </div>
        <div className="flex flex-wrap gap-[7px]">
          <button type="button" className={outlineButton} onClick={() => setPicker({ kind: "completed", order: "" })}>출고 결과 조회</button>
          <button type="submit" form="shipment-order-filter" className={primaryButton}>출고 대상 조회</button>
        </div>
      </div>

      <form id="shipment-order-filter" role="search" aria-label="출고 대상 주문 검색" className="mt-[17px] flex flex-wrap gap-[7px]"
        onSubmit={(event) => {
          event.preventDefault();
          const id = String(new FormData(event.currentTarget).get("order") ?? "").trim();
          setPicker({ kind: "pending", order: id });
        }}>
        <span className={outlineButton}>장소 {order?.locationId ?? locationCode ?? "담당 장소"}</span>
        <span className={outlineButton}>예약 상태 결제 확정</span>
        <input type="search" name="order" aria-label="주문 번호" placeholder="주문 번호" maxLength={64}
          pattern={"[A-Za-z0-9_\\-]+"} className={field + " sm:w-[148px]"} />
      </form>

      {shipment ? <div role="status" className="mt-[14px] rounded-[9px] border border-brand/20 bg-dashboard-active px-3 py-2.5 text-xs text-dashboard-active-text">
        <p className="font-bold">{success ? "주문 전체를 출고했습니다." : "출고 완료"}</p>
        <p className="mt-1 break-words">{shipment.shipmentId} · {inventoryDate(shipment.shippedAt)}</p>
      </div> : <aside className="mt-[14px] rounded-[9px] border border-dashboard-warning/20 bg-dashboard-warning-soft px-3 py-2.5 text-xs text-dashboard-warning">
        <p className="font-bold">전체 수량 확인</p>
        <p className="mt-1">확정 시 주문의 전 품목을 한 번에 출고합니다.</p>
      </aside>}

      <section aria-labelledby="shipment-items-title" className="mt-[14px] min-w-0 overflow-hidden rounded-[9px] border border-outline bg-white">
        <h2 id="shipment-items-title" className="px-[14px] py-[13px] text-sm font-bold">출고 품목</h2>
        {selection && !shown && <p role="status" className="border-t border-outline px-3 py-5 text-xs text-muted">주문을 불러오는 중…</p>}
        {shown?.error && <div className="p-3 pt-0"><CatalogNotice error={shown.error.cause} permission={permission}
          retry={() => setSelection((current) => current && { ...current })} /></div>}
        {!selection && <p className="border-t border-outline px-3 py-5 text-xs text-muted">출고할 주문을 선택해 주세요.</p>}
        {order && <div tabIndex={0} aria-label="출고 품목 표" className="overflow-x-auto">
          <table className="w-full min-w-[510px] text-left text-xs leading-[17.4px]">
            <thead className="border-y border-dashboard-row bg-dashboard-table text-dashboard-menu">
              <tr>{["SKU", "예약 수량", "출고 수량", "상태"].map((heading) =>
                <th key={heading} scope="col" className="px-[13px] py-[10px]">{heading}</th>)}</tr>
            </thead>
            <tbody>
              {order.items.map((item) => <tr key={item.skuId} className="border-b border-dashboard-row last:border-0">
                <th scope="row" className="px-[13px] py-[10px]">{item.skuId}</th>
                <td className="px-[13px] py-[10px]">{item.quantity}</td>
                <td className="px-[13px] py-[10px]">{eligible || shipment ? item.quantity : "—"}</td>
                <td className="px-[13px] py-[10px]">{orderStatus}</td>
              </tr>)}
            </tbody>
          </table>
        </div>}
      </section>
      <div className="mt-3 flex flex-wrap gap-[7px]">
        <button type="button" className={outlineButton} disabled={!order} onClick={() => setModal("detail")}>주문 상세 조회</button>
        <button type="button" className={primaryButton} disabled={!eligible} onClick={() => setModal("confirm")}>주문 전체 출고</button>
      </div>

      {picker && <ShipmentPicker kind={picker.kind} order={picker.order} onClose={() => setPicker(undefined)}
        onSelect={(value) => { setSelection(value); setSuccess(false); setPicker(undefined); }} />}

      <dialog ref={dialog} aria-labelledby="shipment-action-title"
        onCancel={(event) => { event.preventDefault(); closeModal(); }}
        className="fixed inset-0 m-auto max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-lg overflow-y-auto rounded-[10px] border border-outline bg-white p-5 text-ink shadow-lg backdrop:bg-ink/35">
        <header className="mb-4 flex items-center justify-between gap-2">
          <h2 id="shipment-action-title" className="text-lg font-bold">{modal === "confirm" ? "주문 전체 출고 확인" : "주문 상세"}</h2>
          <button type="button" className={outlineButton} disabled={pending} onClick={closeModal}>닫기</button>
        </header>
        {order && <dl className="grid grid-cols-2 gap-3 rounded-[7px] border border-outline p-3 text-sm">
          {[["주문 번호", order.externalTransactionId], ["예약 ID", order.reservationId], ["장소", order.locationId],
            ["전체 수량", order.items.reduce((total, item) => total + item.quantity, 0)], ["상태", orderStatus]].map(([label, value]) => (
            <div key={label}><dt className="text-xs text-muted">{label}</dt><dd className="break-words">{value}</dd></div>
          ))}
        </dl>}
        {failure && <div className="mt-3"><CatalogNotice error={failure.cause} permission={permission} duplicate={conflict} /></div>}
        {modal === "confirm" && <div className="mt-4 flex justify-end">
          <button type="button" className={primaryButton} disabled={pending || !eligible}
            onClick={() => void ship()}>{pending ? "출고 중…" : "출고 확정"}</button>
        </div>}
      </dialog>
    </main>
  );
}
