"use client";

import { useEffect, useState, type FormEvent } from "react";
import { pos, PosError, saleCommand } from "./pos-api";
import { won, type Page } from "./sale-types";

type Item = { externalItemId: string; productName: string; skuId: string; quantity: number };
type RequestLine = { externalItemId: string; quantity: number };
type Attempt = { clientReturnId: string; items: RequestLine[] };
type ReturnRecord = {
  returnId: string; status: string; refundStatus: string | null; refundedAmount: string | null;
  refundIntegrationStatus: string | null;
  items: { externalItemId: string; requestedQuantity: number; normalQuantity: number; defectiveQuantity: number }[];
};
const labels: Record<string, string> = {
  REQUESTED: "검수 대기", PENDING: "처리 대기", RECEIVED: "접수 완료", INSPECTED: "검수 완료",
  REJECTED: "반려", COMPLETED: "완료", SUCCEEDED: "완료", FAILED: "실패",
  REFUND_PENDING: "환불 반영 대기", REFUNDED: "환불 완료",
  RETRY_PENDING: "재시도 대기", REQUIRES_REVIEW: "운영자 확인 필요",
};
const button = "pos-button";
const input = "pos-input";

export function ReturnsPanel({ path, owner, items, canRequest, onAccessError }: {
  path: string; owner: string; items: Item[]; canRequest: boolean; onAccessError: (error: unknown) => void;
}) {
  const key = "pos-return:" + owner + ":" + path;
  const [list, setList] = useState<Page<ReturnRecord>>();
  const [detail, setDetail] = useState<ReturnRecord>();
  const [page, setPage] = useState(0);
  const [revision, setRevision] = useState(0);
  const [quantities, setQuantities] = useState<Record<string, number>>({});
  const [attempt, setAttempt] = useState<Attempt>();
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const request = new AbortController();
    const saved = sessionStorage.getItem(key);
    if (saved) setAttempt(JSON.parse(saved) as Attempt);
    void pos<Page<ReturnRecord>>(path + "?page=" + page + "&size=10", { signal: request.signal })
      .then((result) => { if (!request.signal.aborted) setList(result); })
      .catch((cause) => {
        if (!request.signal.aborted) { onAccessError(cause); setError("반품 내역을 불러오지 못했습니다."); }
      });
    return () => request.abort();
  }, [key, path, page, revision, onAccessError]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    const selected = items.flatMap((item) => {
      const quantity = quantities[item.externalItemId];
      return quantity > 0 ? [{ externalItemId: item.externalItemId, quantity }] : [];
    });
    const pending = attempt ?? { clientReturnId: crypto.randomUUID(), items: selected };
    if (!pending.items.length) { setError("반품할 품목과 수량을 선택해 주세요."); return; }
    setBusy(true);
    setError("");
    setNotice("");
    // 첫 요청의 품목·수량과 키를 보존해 응답이 유실되어도 별도의 반품을 만들지 않는다.
    sessionStorage.setItem(key, JSON.stringify(pending));
    setAttempt(pending);
    try {
      const result = await saleCommand<ReturnRecord>(path, pending.clientReturnId, pending);
      sessionStorage.removeItem(key);
      setAttempt(undefined);
      setQuantities({});
      setDetail(result);
      setPage(0);
      setRevision((value) => value + 1);
      setNotice("반품 요청을 접수했습니다.");
    } catch (cause) {
      onAccessError(cause);
      if (cause instanceof PosError && [400, 404, 409].includes(cause.status) && cause.code !== "OPERATION_IN_PROGRESS") {
        sessionStorage.removeItem(key);
        setAttempt(undefined);
      }
      setError(cause instanceof PosError && cause.code === "QUANTITY_LIMIT_EXCEEDED"
        ? "남은 반품 가능 수량을 초과했습니다."
        : cause instanceof PosError && cause.code === "RETURN_WINDOW_EXPIRED"
          ? "반품 접수 기간 7일이 지났습니다."
          : "반품을 확인하지 못했습니다. 판매 상태와 연결을 확인해 주세요.");
    } finally { setBusy(false); }
  }

  async function check(returnId: string) {
    setBusy(true);
    setError("");
    try {
      const result = await pos<ReturnRecord>(path + "/" + returnId);
      setDetail(result);
      setList((current) => current && ({ ...current, items: current.items.map((entry) => entry.returnId === returnId ? result : entry) }));
    } catch (cause) {
      onAccessError(cause);
      setError("ERP의 반품 검수 상태를 확인하지 못했습니다.");
    } finally { setBusy(false); }
  }

  return (
    <section className="rounded-lg border border-outline bg-white p-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-sm font-bold">반품 · 환불</h2>
        <button className="cursor-pointer text-sm text-brand underline" onClick={() => { setError(""); setRevision((value) => value + 1); }}>내역 새로고침</button>
      </div>
      {error && <p role="alert" className="mt-3 text-sm text-red-800">{error}</p>}
      {notice && <p role="status" className="mt-3 text-sm text-green-800">{notice}</p>}
      {(canRequest || attempt) && <form className="mt-4 grid gap-2 border-b border-outline pb-4 text-sm" onSubmit={submit}>
        <h3 className="font-semibold">반품 수량</h3>
        {!attempt && items.map((item) => (
          <label key={item.externalItemId} className="flex flex-wrap items-center justify-between gap-2">
            <span>{item.productName} · {item.skuId} <small className="text-muted">원거래 {item.quantity}개</small></span>
            <input className={input + " w-20"} type="number" min={0} max={item.quantity} value={quantities[item.externalItemId] ?? 0}
              aria-label={item.skuId + " 반품 수량"} disabled={busy} onChange={(event) => {
                const quantity = event.target.valueAsNumber || 0;
                setQuantities((old) => ({ ...old, [item.externalItemId]: quantity }));
              }} />
          </label>
        ))}
        <button className={button + " mt-2 justify-self-end"} disabled={busy || (!attempt && !Object.values(quantities).some((value) => value > 0))}>
          {attempt ? "동일 반품 다시 확인" : "반품 접수"}
        </button>
      </form>}
      <ul className="mt-3 divide-y divide-outline text-sm">
        {list?.items.map((entry) => <li key={entry.returnId} className="flex flex-wrap items-center justify-between gap-3 py-2">
          <span>반품 #{entry.returnId} · {labels[entry.status] ?? entry.status}</span>
          <button className="cursor-pointer text-brand underline disabled:opacity-50" disabled={busy} onClick={() => void check(entry.returnId)}>
            반품 #{entry.returnId} 검수·환불 확인
          </button>
        </li>)}
      </ul>
      {list?.items.length === 0 && <p className="text-sm text-muted">접수된 반품이 없습니다.</p>}
      {list && (list.page > 0 || list.hasNext) && <nav aria-label="반품 페이지" className="mt-2 flex gap-3 text-sm">
        <button className={button} disabled={list.page === 0 || list.page !== page} onClick={() => setPage(page - 1)}>이전</button>
        <button className={button} disabled={!list.hasNext || list.page !== page} onClick={() => setPage(page + 1)}>다음</button>
      </nav>}
      {detail && <div className="mt-3 rounded-md bg-brand-soft p-3 text-sm" aria-live="polite">
        <p className="font-semibold">반품 #{detail.returnId} · {labels[detail.status] ?? detail.status}</p>
        {detail.items.map((line) => <p key={line.externalItemId} className="mt-1">
          {items.find((item) => item.externalItemId === line.externalItemId)?.skuId ?? line.externalItemId}
          {" · 요청 " + line.requestedQuantity + "개 · 정상 " + line.normalQuantity + "개 · 불량 " + line.defectiveQuantity + "개"}
        </p>)}
        <p className="mt-2">환불 {detail.refundStatus ? (labels[detail.refundStatus] ?? detail.refundStatus) : "검수 결과 대기"}
          {detail.refundedAmount && " · " + won.format(BigInt(detail.refundedAmount))}
          {detail.refundIntegrationStatus && " · ERP " + (labels[detail.refundIntegrationStatus] ?? detail.refundIntegrationStatus)}
        </p>
      </div>}
    </section>
  );
}
