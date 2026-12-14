"use client";

import { useEffect, useRef, useState } from "react";

import type { StaffSession } from "../auth/contract";
import type { Page } from "../catalog/api";
import { CatalogNotice, CatalogPagination, field, outlineButton, primaryButton, selectedButton, textLink } from "../catalog/controls";
import { inventoryDate } from "../inventory/format";
import { actionLabels, confirmReceipt, createDraft, editDraft, listOrders, listReceipts, listReceivable, orderAction,
  orderStatuses, requestId, type Action, type Draft, type OrderItem, type OrderStatus, type PurchaseOrder, type Receipt, type ReceivableOrder } from "./api";
import { PurchaseDialog, type DialogMode } from "./dialog";

const views = { orders: "발주 목록", receivable: "입고 대상", receipts: "입고 내역" };
type View = keyof typeof views;
type Row = PurchaseOrder | ReceivableOrder | Receipt;
const empty = { supplier: "", status: "", order: "" };
const permission = "이 발주 또는 입고 목록을 조회할 권한이 없습니다.";
const itemHeaders = ["SKU", "발주량", "입고 확정", "취소량", "추가 입고 가능", "상태"];

function isPurchaseOrder(row: Row): row is PurchaseOrder {
  return "supplierId" in row && "requestedBy" in row;
}

function itemStatus(item: OrderItem, order: OrderStatus) {
  if (item.cancelledQuantity > 0) return item.receivedQuantity > 0 ? "잔량 취소" : "취소";
  if (item.receivedQuantity === item.orderedQuantity) return "입고 완료";
  if (item.receivedQuantity > 0) return "부분 입고";
  return order === "PARTIALLY_RECEIVED" ? "입고 대기" : orderStatuses[order];
}

export function PurchaseWorkspace({ staff }: { staff: StaffSession }) {
  const buyer = staff.roles.includes("PURCHASE_OPERATOR");
  const approver = staff.roles.includes("PURCHASE_APPROVER");
  const location = staff.locationIds[0];
  const worker = staff.roles.includes("INVENTORY_OPERATOR") && !!location;
  const [query, setQuery] = useState({ ...empty, view: (buyer || approver ? "orders" : "receivable") as View, page: 0 });
  const [result, setResult] = useState<{ query: typeof query; page?: Page<Row>; error?: { cause: unknown } }>();
  const [selected, setSelected] = useState<Row>();
  const [dialog, setDialog] = useState<DialogMode>();
  const [failure, setFailure] = useState<{ cause: unknown }>();
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const writing = useRef(false);
  const operations = useRef(new Map<string, string>());
  const allowed = buyer || approver || worker;

  // 목록의 필터·페이지 전환에 앞서 시작한 요청이 새 화면을 덮지 않게 한다.
  useEffect(() => {
    if (!allowed) return;
    const aborter = new AbortController();
    const fetchPage = query.view === "orders" ? listOrders(query.supplier, query.status, query.page, aborter.signal)
      : query.view === "receivable" ? listReceivable(query.order, query.page, aborter.signal)
        : listReceipts(query.order, query.page, aborter.signal);
    fetchPage.then((page) => {
      if (!aborter.signal.aborted) setResult({ query, page });
    }).catch((cause: unknown) => {
      if (!aborter.signal.aborted) setResult({ query, error: { cause } });
    });
    return () => aborter.abort();
  }, [allowed, query]);

  const shown = result?.query === query ? result : undefined;
  const rows = shown?.page?.items ?? [];
  const order = selected && !("receiptId" in selected) ? selected : undefined;
  const purchase = selected && isPurchaseOrder(selected) ? selected : undefined;
  const receipt = selected && "receiptId" in selected ? selected : undefined;
  const receiptAllowed = worker && order && ["CONFIRMED", "PARTIALLY_RECEIVED"].includes(order.status)
    && order.items.some((line) => line.remainingQuantity > 0);
  const actions: Action[] = [];
  if (purchase) {
    if (buyer && purchase.status === "DRAFT" && purchase.requestedBy === staff.employeeId) actions.push("SUBMIT");
    if (approver && purchase.status === "SUBMITTED" && purchase.requestedBy !== staff.employeeId) actions.push("APPROVE", "REJECT");
    if (buyer && purchase.status === "APPROVED") actions.push("CONFIRM");
    if (buyer && ["CONFIRMED", "PARTIALLY_RECEIVED"].includes(purchase.status)) actions.push("CANCEL_REMAINDER");
  }

  function changeView(view: View) {
    setSelected(undefined);
    setNotice("");
    setQuery({ ...empty, view, page: 0 });
  }

  function close() {
    if (writing.current) return;
    operations.current.clear();
    setDialog(undefined);
    setFailure(undefined);
  }

  async function mutate(identity: string, task: (key: string) => Promise<Row>, message: string) {
    if (writing.current) return;
    writing.current = true;
    setBusy(true);
    setFailure(undefined);
    // 같은 요청의 응답이 유실되면 다이얼로그가 열린 동안 동일 키로 재요청한다.
    const key = operations.current.get(identity) ?? requestId();
    operations.current.set(identity, key);
    try {
      const output = await task(key);
      setSelected(output);
      if ("receiptId" in output) {
        setQuery({ ...empty, view: "receipts", order: output.purchaseOrderId, page: 0 });
      } else {
        setQuery((previous) => previous.view === "orders" ? { ...previous } : { ...empty, view: "orders", page: 0 });
      }
      setNotice(message);
      setDialog(undefined);
      operations.current.clear();
    } catch (cause) {
      setFailure({ cause });
    } finally {
      writing.current = false;
      setBusy(false);
    }
  }

  function saveDraft(input: Draft) {
    if (dialog?.kind === "create") void mutate("create", (key) => createDraft(input, key), "발주 초안을 저장했습니다.");
    if (dialog?.kind === "edit") {
      const id = dialog.order.purchaseOrderId;
      void mutate("edit", () => editDraft(id, input), "발주 초안을 수정했습니다.");
    }
  }

  return (
    <main className="min-w-0 px-4 pt-[27px] pb-10 sm:px-[25px]">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-[26px] leading-[33.8px] font-bold tracking-[-0.045em]">발주 · 입고</h1>
          <p className="mt-1 text-xs text-muted">{selected?.purchaseOrderId ?? "발주서와 입고 내역"}{location ? " · " + location : ""}</p>
        </div>
        {buyer && <button type="button" className={primaryButton} onClick={() => setDialog({ kind: "create" })}>발주 작성</button>}
      </header>

      {!allowed && <p role="alert" className="mt-4 rounded-[7px] border border-danger/20 bg-danger-soft p-3 text-sm text-danger">{permission}</p>}
      {allowed && <>
        <div role="group" aria-label="발주 및 입고 보기" className="mt-[17px] flex flex-wrap gap-[7px]">
          {(Object.keys(views) as View[]).filter((view) => view === "orders" ? buyer || approver : worker).map((view) =>
            <button type="button" key={view} className={query.view === view ? selectedButton : outlineButton}
              aria-pressed={query.view === view} onClick={() => changeView(view)}>{views[view]}</button>)}
        </div>
        <form key={query.view} role="search" aria-label={views[query.view] + " 검색"} className="mt-[14px] flex flex-wrap gap-[7px]"
          onSubmit={(event) => {
            event.preventDefault();
            const data = new FormData(event.currentTarget);
            setSelected(undefined);
            setNotice("");
            setQuery({ view: query.view, page: 0, supplier: String(data.get("supplier") ?? "").trim(),
              status: String(data.get("status") ?? ""), order: String(data.get("order") ?? "").trim() });
          }}>
          {query.view === "orders" ? <>
            <input name="supplier" type="search" aria-label="거래처 ID 검색" placeholder="거래처 전체 (ID)"
              pattern="[1-9][0-9]{0,18}" maxLength={19} className={field + " sm:w-[180px]"} />
            <select name="status" aria-label="발주 상태 검색" className={field + " sm:w-[140px]"}>
              <option value="">전체 상태</option>
              {Object.entries(orderStatuses).filter(([status]) => buyer || status === "SUBMITTED").map(([status, label]) =>
                <option key={status} value={status}>{label}</option>)}
            </select>
          </> : <>
            <span className={outlineButton}>장소 {location}</span>
            <input name="order" type="search" aria-label="발주 번호 검색" placeholder="발주 번호"
              pattern={"[A-Za-z0-9_\\-]+"} maxLength={64} defaultValue={query.order} className={field + " sm:w-[205px]"} />
          </>}
          <button type="submit" className={outlineButton}>검색</button>
        </form>

        {notice && <p role="status" className="mt-3 text-sm font-bold text-dashboard-active-text">{notice}</p>}
        <section className="mt-[14px] min-w-0 overflow-hidden rounded-[9px] border border-outline bg-white" aria-labelledby="purchase-list-title">
          <h2 id="purchase-list-title" className="px-[14px] py-[13px] text-sm font-bold">{views[query.view]}</h2>
          {!shown ? <p role="status" className="border-t border-outline px-3 py-4 text-xs text-muted">목록을 불러오는 중…</p>
            : shown.error ? <div className="p-3 pt-0"><CatalogNotice error={shown.error.cause} permission={permission}
              retry={() => setQuery((previous) => ({ ...previous }))} /></div>
              : <div tabIndex={0} aria-label={views[query.view] + " 표"} className="overflow-x-auto">
                <table className="w-full min-w-[490px] text-left text-xs">
                  <thead className="border-y border-dashboard-row bg-dashboard-table"><tr>
                    <th scope="col" className="px-3 py-2">{query.view === "receipts" ? "입고 번호" : "발주 번호"}</th>
                    <th scope="col" className="px-3 py-2">{query.view === "receipts" ? "발주 번호" : "상태"}</th>
                    <th scope="col" className="px-3 py-2">{query.view === "orders" ? "거래처 ID" : query.view === "receipts" ? "확정 시각" : "품목 수"}</th>
                  </tr></thead>
                  <tbody>
                    {rows.map((row) => {
                      const id = "receiptId" in row ? row.receiptId : row.purchaseOrderId;
                      return <tr key={id} className="border-b border-dashboard-row last:border-0">
                        <th scope="row" className="px-3 py-2"><button type="button" className={textLink}
                          onClick={() => { setSelected(row); setNotice(""); }}>{id}</button></th>
                        <td className="px-3 py-2">{"receiptId" in row ? row.purchaseOrderId : orderStatuses[row.status]}</td>
                        <td className="px-3 py-2">{"supplierId" in row ? row.supplierId
                          : "receiptId" in row ? inventoryDate(row.confirmedAt) : row.items.length}</td>
                      </tr>;
                    })}
                    {!rows.length && <tr><td colSpan={3} className="px-3 py-4 text-muted">조회된 {views[query.view]}이 없습니다.</td></tr>}
                  </tbody>
                </table>
              </div>}
        </section>
        {shown?.page && <div className="mt-3 flex justify-end"><CatalogPagination label={views[query.view] + " 페이지"}
          page={shown.page.page} hasNext={shown.page.hasNext} onPage={(page) => setQuery((value) => ({ ...value, page }))} /></div>}
      </>}

      {order && <section className="mt-[14px] min-w-0 overflow-hidden rounded-[9px] border border-outline bg-white" aria-labelledby="purchase-items-title">
        <h2 id="purchase-items-title" className="px-[14px] py-[13px] text-sm font-bold">발주 품목</h2>
        <div tabIndex={0} aria-label="발주 품목 표" className="overflow-x-auto">
          <table className="w-full min-w-[620px] text-left text-xs">
            <thead className="border-y border-dashboard-row bg-dashboard-table"><tr>
              {(purchase ? [...itemHeaders, "매입단가"] : itemHeaders).map((header) =>
                <th key={header} scope="col" className="px-3 py-2">{header}</th>)}
            </tr></thead>
            <tbody>{order.items.map((line) => <tr key={line.purchaseItemId} className="border-b border-dashboard-row last:border-0">
              <th scope="row" className="px-3 py-2">{line.skuId}</th>
              {[line.orderedQuantity, line.receivedQuantity, line.cancelledQuantity, line.remainingQuantity,
                itemStatus(line, order.status), ...("unitCost" in line ? [String(line.unitCost) + "원"] : [])].map((value, index) =>
                <td key={index} className="px-3 py-2">{value}</td>)}
            </tr>)}</tbody>
          </table>
        </div>
      </section>}
      {receipt && <section className="mt-[14px] rounded-[9px] border border-outline bg-white p-3" aria-label="확정 입고 상세">
        <p className="text-sm break-words"><span className="font-bold">{receipt.receiptId}</span> · {receipt.locationId} · {inventoryDate(receipt.confirmedAt)}</p>
        <ul className="mt-2 text-xs">{receipt.items.map((item) =>
          <li key={item.purchaseItemId}>발주 품목 {item.purchaseItemId} · 입고 {item.quantity}개</li>)}</ul>
      </section>}
      <div className="mt-3 flex flex-wrap gap-[7px]">
        {buyer && purchase?.status === "DRAFT" && <button type="button" className={outlineButton}
          onClick={() => setDialog({ kind: "edit", order: purchase })}>초안 수정</button>}
        {purchase && actions.map((action) => <button key={action} type="button" className={outlineButton}
          onClick={() => setDialog({ kind: "action", action, order: purchase })}>{actionLabels[action]}</button>)}
        {receiptAllowed && <button type="button" className={primaryButton}
          onClick={() => setDialog({ kind: "receipt", order })}>부분 입고 확정</button>}
      </div>

      {dialog && <PurchaseDialog mode={dialog} location={location} busy={busy} error={failure} onClose={close}
        onDraft={saveDraft} onAction={(reason) => {
          if (dialog.kind === "action") {
            const { action, order } = dialog;
            void mutate(JSON.stringify({ action, reason }),
              (key) => orderAction(order.purchaseOrderId, action, reason, key), actionLabels[action] + " 처리했습니다.");
          }
        }} onReceipt={(items) => {
          if (dialog.kind === "receipt" && location) {
            const id = dialog.order.purchaseOrderId;
            void mutate(JSON.stringify(items), (key) => confirmReceipt(id, location, items, key), "입고를 확정했습니다.");
          }
        }} />}
    </main>
  );
}
