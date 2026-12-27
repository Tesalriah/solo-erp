"use client";

import { useEffect, useState } from "react";
import { pos, PosError, saleCommand, type Session, type Sku, type Stock } from "./pos-api";

type Pick = Sku & { name: string; stock: Stock | null };
type Line = { skuId: string; name: string; price: string; quantity: number; limit: number };
type SaleLine = { skuId: string; productName: string; quantity: number; paidAmount: string };
type Sale = { saleId: string; status: string; integrationStatus: string; items: SaleLine[] };
type Receipt = { saleId: string; receiptNumber: string; completedAt: string; paidAmount: string; items: SaleLine[] };
type Attempt = { clientSaleId: string; terminalId: string; items: { skuId: string; quantity: number }[]; saleId?: string };

const currency = new Intl.NumberFormat("ko-KR", { style: "currency", currency: "KRW" });
const statuses: Record<string, string> = {
  PENDING_PAYMENT: "결제 대기", PENDING_ERP: "ERP 반영 대기", COMPLETED: "판매 완료",
  CANCEL_PENDING: "취소 반영 대기", CANCELLED: "판매 취소",
};

function failure(error: unknown, fallback: string) {
  if (!(error instanceof PosError)) return fallback;
  switch (error.code) {
    case "INSUFFICIENT_STOCK": return "가용재고가 부족해요. 재고를 다시 조회해 주세요.";
    case "RESERVATION_ON_HOLD": return "이 매장의 재고가 보류 중이에요.";
    case "RESERVATION_REJECTED": return "판매 품목의 재고를 예약할 수 없어요. 수량과 상품을 확인해 주세요.";
    default: return fallback;
  }
}

export function SalePanel({ session, selected, onReset, onAccessError }: {
  session: Session; selected?: Pick; onReset: () => void; onAccessError: (error: unknown) => void;
}) {
  const storageKey = "pos-sale:" + session.storeId + ":" + session.employeeId;
  const [attempt, setAttempt] = useState<Attempt>();
  const [sale, setSale] = useState<Sale>();
  const [receipt, setReceipt] = useState<Receipt>();
  const [terminal, setTerminal] = useState("");
  const [terminals, setTerminals] = useState<string[]>();
  const [lines, setLines] = useState<Line[]>([]);
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    const signal = new AbortController();
    async function load() {
      try {
        const previous = sessionStorage.getItem(storageKey);
        if (previous) setAttempt(JSON.parse(previous) as Attempt);
        const codes = await pos<string[]>("sales/terminals", { signal: signal.signal });
        if (signal.signal.aborted) return;
        setTerminals(codes);
        setTerminal(codes[0] ?? "");
      } catch (error) {
        if (!signal.signal.aborted) {
          setMessage("활성 단말을 조회하지 못했어요. 페이지를 새로고침해 주세요.");
          if (error instanceof PosError && [401, 403].includes(error.status)) onAccessError(error);
        }
      } finally {
        if (!signal.signal.aborted) setReady(true);
      }
    }
    void load();
    return () => signal.abort();
  }, [storageKey, onAccessError]);

  function remember(next?: Attempt) {
    // ERP 응답을 잃거나 새로고침해도 처음과 같은 판매 요청과 멱등 키를 사용한다.
    if (next) sessionStorage.setItem(storageKey, JSON.stringify(next));
    else sessionStorage.removeItem(storageKey);
    setAttempt(next);
  }

  function add() {
    if (!selected?.stock?.reservationAvailable || selected.stock.availableQuantity < 1 || attempt || !ready) return;
    const stock = selected.stock;
    setMessage("");
    setLines((current) => {
      const old = current.find((line) => line.skuId === selected.skuId);
      if (old) return current.map((line) => line === old
        ? { ...line, limit: stock.availableQuantity, quantity: Math.min(line.quantity + 1, stock.availableQuantity) }
        : line);
      return [...current, { skuId: selected.skuId, name: selected.name, price: selected.basePrice, quantity: 1, limit: stock.availableQuantity }];
    });
  }

  function update(skuId: string, value: number) {
    setLines((current) => current.map((line) => line.skuId === skuId
      ? { ...line, quantity: Math.min(line.limit, Math.max(1, Math.trunc(value))) } : line));
  }

  async function readSale(id: string) {
    const current = await pos<Sale>("sales/" + id);
    setSale(current);
    if (current.status === "COMPLETED" && current.integrationStatus === "SUCCEEDED") {
      setReceipt(await pos<Receipt>("sales/" + id + "/receipt"));
    }
  }

  async function perform(work: () => Promise<void>, fallback: string) {
    if (busy) return;
    setBusy(true);
    setMessage("");
    try {
      await work();
    } catch (error) {
      if (error instanceof PosError && [401, 403].includes(error.status)) onAccessError(error);
      else setMessage(failure(error, fallback));
    } finally {
      setBusy(false);
    }
  }

  function reserve() {
    void perform(async () => {
      const request = attempt ?? {
        clientSaleId: crypto.randomUUID(), terminalId: terminal,
        items: lines.map(({ skuId, quantity }) => ({ skuId, quantity })),
      };
      remember(request);
      try {
        const result = await saleCommand<Sale>("sales", request.clientSaleId, {
          clientSaleId: request.clientSaleId, terminalId: request.terminalId, items: request.items,
        });
        remember({ ...request, saleId: result.saleId });
        setSale(result);
      } catch (error) {
        // 명확히 거절된 입력은 수정할 수 있다. 처리 중이거나 응답이 유실된 건은 동일 요청으로 복구한다.
        if (error instanceof PosError && [
          "VALIDATION_FAILED", "RESERVATION_REJECTED",
        ].includes(error.code ?? "")) remember();
        throw error;
      }
    }, "판매 생성을 확인하지 못했어요. 같은 요청으로 다시 확인할 수 있어요.");
  }

  function settle(action: "payments" | "cancellations") {
    if (!attempt?.saleId) return;
    const { clientSaleId, saleId } = attempt;
    const key = (action === "payments" ? "pay-" : "cancel-") + clientSaleId;
    void perform(async () => {
      try {
        await saleCommand("sales/" + saleId + "/" + action, key, action === "payments" ? { clientPaymentId: key } : {});
      } catch (error) {
        // 작업 상태가 먼저 바뀐 경우 새 거래를 만들지 않고 같은 판매의 현재 상태를 읽는다.
        await readSale(saleId);
        throw error;
      }
      await readSale(saleId);
    }, "판매 상태를 확인하지 못했어요. 상태를 조회한 후 다시 시도해 주세요.");
  }

  function reset() {
    remember();
    setSale(undefined);
    setReceipt(undefined);
    setLines([]);
    setMessage("");
    onReset();
  }

  const total = sale
    ? sale.items.reduce((sum, line) => sum + BigInt(line.paidAmount), BigInt(0))
    : lines.reduce((sum, line) => sum + BigInt(line.price) * BigInt(line.quantity), BigInt(0));

  return (
    <aside className="rounded-lg border border-outline bg-white p-4 md:col-start-2 md:row-start-1 md:row-span-2">
      <h2 className="mb-3 text-sm font-bold">{receipt ? "영수증" : "현재 판매 품목"}</h2>
      {message && <p role="alert" className="mb-3 text-sm text-red-800">{message}</p>}
      {attempt ? (
        <div className="grid gap-3 text-sm">
          {sale ? <p role="status" className="rounded-md bg-brand-soft p-2 font-semibold">
            {sale.integrationStatus === "REQUIRES_REVIEW" ? "운영자 확인 필요" : statuses[sale.status] ?? sale.status} · {sale.saleId}
          </p> : <p role="status">저장된 판매의 상태를 확인해 주세요.</p>}
          <ul className="divide-y divide-outline">{sale?.items.map((item) => (
            <li key={item.skuId} className="flex justify-between gap-3 py-2">
              <span>{item.productName} × {item.quantity}</span><span>{currency.format(BigInt(item.paidAmount))}</span>
            </li>
          ))}</ul>
          {receipt && <div className="rounded-md border border-green-200 bg-green-50 p-3 text-green-950">
            <p className="font-semibold">{receipt.receiptNumber}</p>
            <p>{new Date(receipt.completedAt).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" })}</p>
            <p>결제액 {currency.format(BigInt(receipt.paidAmount))}</p>
          </div>}
          {!attempt.saleId && <button className="pos-button" disabled={busy} onClick={reserve}>판매 생성 다시 확인</button>}
          {attempt.saleId && !receipt && <button className="pos-button" disabled={busy} onClick={() =>
            void perform(() => readSale(attempt.saleId!), "판매 상태를 확인하지 못했어요.")}>판매 상태 확인</button>}
          {sale?.status === "PENDING_PAYMENT" && <>
            <button className="pos-button" disabled={busy} onClick={() => settle("payments")}>모의 결제</button>
            <button className="cursor-pointer text-brand underline disabled:opacity-50" disabled={busy} onClick={() => settle("cancellations")}>판매 취소</button>
          </>}
          {(receipt || sale?.status === "CANCELLED") && <button className="pos-button" onClick={reset}>새 판매</button>}
        </div>
      ) : (
        <div className="grid gap-3 text-sm">
          <label className="grid gap-1 text-muted">매장 단말
            <select className="pos-input" value={terminal} onChange={(event) => setTerminal(event.target.value)} disabled={!terminals?.length}>
              {!terminals?.length && <option value="">{ready ? "사용 가능한 단말 없음" : "불러오는 중"}</option>}
              {terminals?.map((code) => <option key={code}>{code}</option>)}
            </select>
          </label>
          <button className="pos-button" disabled={!ready || !selected?.stock?.reservationAvailable || !selected.stock.availableQuantity || lines.length >= 100} onClick={add}>
            선택 SKU 추가
          </button>
          {lines.length === 0 && <p className="text-muted">검색 결과에서 SKU를 선택해 추가하세요.</p>}
          <ul className="divide-y divide-outline">{lines.map((line) => (
            <li key={line.skuId} className="grid gap-2 py-2">
              <span className="font-semibold">{line.name} · {line.skuId}</span>
              <div className="flex flex-wrap items-center justify-between gap-2">
                <label className="flex items-center gap-1">수량
                  <input className="pos-input w-20" aria-label={line.skuId + " 판매 수량"} type="number" min={1}
                    max={line.limit} value={line.quantity} onChange={(event) => update(line.skuId, Number(event.target.value))} />
                </label>
                <span>{currency.format(BigInt(line.price) * BigInt(line.quantity))}</span>
                <button className="cursor-pointer text-brand underline" onClick={() => setLines((current) => current.filter((item) => item.skuId !== line.skuId))}>삭제</button>
              </div>
            </li>
          ))}</ul>
          <p className="flex justify-between border-t border-outline pt-3 font-bold"><span>합계</span>{currency.format(total)}</p>
          <button className="pos-button" disabled={busy || !terminal || !lines.length} onClick={reserve}>판매 생성</button>
        </div>
      )}
    </aside>
  );
}
