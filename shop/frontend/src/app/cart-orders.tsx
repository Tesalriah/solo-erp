"use client";

import Link from "next/link";
import { useEffect, useState, type FormEvent } from "react";
import { ReturnsPanel } from "./returns-panel";
import { explain, json, shop, ShopError, won, type Cart, type Order, type Page } from "./shop-api";

type SessionError = (error: unknown) => boolean;

function Quantity({ sku, initial, disabled, onSave }: {
  sku: string; initial: number; disabled: boolean; onSave: (value: number) => Promise<void>;
}) {
  const [quantity, setQuantity] = useState(initial);
  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    void onSave(quantity);
  }
  return (
    <form className="flex flex-wrap items-center gap-2" onSubmit={save}>
      <input className="shop-input w-[5.5rem]" aria-label={sku + " 장바구니 수량"} type="number" min={1} max={2147483647}
        value={quantity} onChange={(event) => setQuantity(event.target.valueAsNumber || 1)} required disabled={disabled} />
      <button className="shop-link" disabled={disabled || quantity === initial}>수정</button>
    </form>
  );
}

export function CartView({ memberId, onOrder, onAuthError }: {
  memberId: string; onOrder: (id: string) => void; onAuthError: SessionError;
}) {
  const key = "shop-order-attempt:" + memberId;
  const [cart, setCart] = useState<Cart>();
  const [attempt, setAttempt] = useState("");
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [retry, setRetry] = useState(0);

  useEffect(() => {
    const request = new AbortController();
    setAttempt(sessionStorage.getItem(key) ?? "");
    void shop<Cart>("cart", { signal: request.signal }).then((result) => {
      if (!request.signal.aborted) { setCart(result); setMessage(""); }
    }).catch((error) => {
      if (!request.signal.aborted && !onAuthError(error)) setMessage(explain(error));
    });
    return () => request.abort();
  }, [key, onAuthError, retry]);

  async function work(action: () => Promise<void>) {
    if (busy) return;
    setBusy(true);
    setMessage("");
    try { await action(); }
    catch (error) { if (!onAuthError(error)) setMessage(explain(error)); }
    finally { setBusy(false); }
  }

  async function createOrder() {
    const id = attempt || crypto.randomUUID();
    // 예약 응답 유실이나 화면 새로고침 후에도 회원별 첫 주문 식별자를 그대로 쓴다.
    sessionStorage.setItem(key, id);
    setAttempt(id);
    try {
      const existing = attempt ? (await shop<Page<Order>>("orders?clientOrderId=" + encodeURIComponent(id))).items[0] : undefined;
      const order = existing ?? await shop<Order>("orders", json("POST", { clientOrderId: id }, id));
      sessionStorage.removeItem(key);
      setAttempt("");
      onOrder(order.orderId);
    } catch (error) {
      if (error instanceof ShopError && ["INSUFFICIENT_STOCK", "RESERVATION_ON_HOLD", "RESERVATION_REJECTED", "STATE_CONFLICT", "VALIDATION_FAILED"].includes(error.code ?? "")) {
        sessionStorage.removeItem(key);
        setAttempt("");
      }
      throw error;
    }
  }

  const total = cart?.items.reduce((sum, line) => sum + BigInt(line.unitPrice) * BigInt(line.quantity), BigInt(0));
  return (
    <>
      <h1 className="text-[26px] font-bold">장바구니 · 결제</h1>
      <p className="mb-4 mt-1 text-sm text-muted">장바구니 › 결제</p>
      {cart && <p className="mb-4 w-fit rounded-md border border-outline bg-white px-3 py-2 text-sm">배송 상품 {cart.items.length}종</p>}
      {message && <p className="mb-4 text-sm text-red-800" role="alert">{message}</p>}
      {!cart && <p className="mb-4 text-sm text-muted" role="status">{message ? "장바구니를 불러오지 못했습니다." : "장바구니를 불러오는 중입니다."}
        {message && <button className="shop-link ml-3" onClick={() => setRetry(retry + 1)}>다시 조회</button>}
      </p>}
      {(cart || attempt) && <div className="grid items-start gap-4 md:grid-cols-[7fr_3fr]">
        <section className="shop-panel">
          <h2 className="mb-3 text-sm font-bold">주문 품목</h2>
          {cart?.items.length === 0 && <p className="text-sm text-muted">장바구니가 비어 있습니다.</p>}
          <ul className="divide-y divide-outline">
            {cart?.items.map((item) => <li key={item.skuId} className="grid gap-3 py-3 text-sm sm:grid-cols-[1fr_auto_auto] sm:items-center">
              <div><p className="font-semibold">{item.productName} · {item.skuId}</p>
                <p className={item.reservationAvailable ? "text-muted" : "text-red-800"}>
                  {won.format(BigInt(item.unitPrice))} / 개{!item.reservationAvailable && " · 현재 예약 불가"}
                </p>
              </div>
              <Quantity key={item.quantity} sku={item.skuId} initial={item.quantity} disabled={busy || !!attempt}
                onSave={(quantity) => work(async () => {
                  setCart(await shop<Cart>("cart/items/" + encodeURIComponent(item.skuId), json("PUT", { quantity })));
                })} />
              <button className="shop-link w-fit" disabled={busy || !!attempt} onClick={() => void work(async () => {
                await shop<void>("cart/items/" + encodeURIComponent(item.skuId), { method: "DELETE" });
                setCart(await shop<Cart>("cart"));
              })} aria-label={item.skuId + " 삭제"}>삭제</button>
            </li>)}
          </ul>
        </section>
        <aside className="shop-panel grid gap-3">
          <h2 className="border-b border-outline pb-3 text-sm font-bold">결제 요약</h2>
          <p className="flex justify-between text-sm"><span className="text-muted">모의 결제</span><strong>예약 성공 후 진행</strong></p>
          <p className="flex justify-between border-t border-outline pt-3 font-bold"><span>합계</span>{total === undefined ? "확인 중" : won.format(total)}</p>
          <button className="shop-button" disabled={busy || (!attempt && (!cart?.items.length || cart.items.some((item) => !item.reservationAvailable)))}
            onClick={() => void work(createOrder)}>{attempt ? "이전 주문 다시 확인" : "재고 예약 후 결제"}</button>
        </aside>
      </div>}
    </>
  );
}

const labels: Record<string, string> = {
  PENDING_PAYMENT: "결제 대기", PENDING_ERP: "ERP 반영 대기", PAID: "결제 완료", CONFIRMED: "주문 확정",
  SHIPPED: "출고 완료", CANCEL_PENDING: "취소 처리 중", CANCELLED: "취소 완료",
};

export function Orders({ orderId, memberId, onAuthError }: {
  orderId: string | null; memberId: string; onAuthError: SessionError;
}) {
  const [list, setList] = useState<Page<Order>>();
  const [order, setOrder] = useState<Order>();
  const [message, setMessage] = useState("");
  const [page, setPage] = useState(0);
  const [retry, setRetry] = useState(0);
  const [busy, setBusy] = useState(false);

  async function cancel() {
    if (!order || busy) return;
    const key = "cancel-" + order.orderId;
    setBusy(true);
    setMessage("");
    try {
      setOrder(await shop<Order>("orders/" + order.orderId + "/cancellations", json("POST", {}, key)));
    } catch (error) {
      if (!onAuthError(error)) {
        setMessage(error instanceof ShopError && error.code === "STATE_CONFLICT"
          ? "현재 주문 상태에서는 취소할 수 없습니다. 주문 상태를 새로 확인해 주세요." : explain(error));
      }
    } finally { setBusy(false); }
  }

  useEffect(() => {
    const request = new AbortController();
    setMessage("");
    setList(undefined);
    setOrder(undefined);
    const load = orderId ? shop<Order>("orders/" + orderId, { signal: request.signal }).then((data) => {
      if (!request.signal.aborted) setOrder(data);
    }) : shop<Page<Order>>("orders?page=" + page + "&size=12", { signal: request.signal }).then((data) => {
      if (!request.signal.aborted) setList(data);
    });
    void load.catch((error) => {
      if (!request.signal.aborted && !onAuthError(error)) setMessage(explain(error));
    });
    return () => request.abort();
  }, [orderId, page, retry, onAuthError]);

  return (
    <>
      <h1 className="mb-4 text-[26px] font-bold">{orderId ? "주문 상세" : "내 주문 · 반품"}</h1>
      {orderId && <Link className="shop-link mb-4 inline-block text-sm" href="/orders">주문 목록으로</Link>}
      {message ? <p className="shop-panel text-sm" role="alert">{message} <button className="shop-link ml-2" onClick={() => setRetry(retry + 1)}>다시 조회</button></p>
        : !(orderId ? order : list) && <p role="status" className="text-sm text-muted">주문을 불러오는 중입니다.</p>}
      {!orderId && list && (
        <section className="shop-panel">
          {list.items.length ? <ul className="divide-y divide-outline">{list.items.map((item) =>
            <li className="flex justify-between gap-3 py-3 text-sm" key={item.orderId}>
              <Link className="shop-link" href={"/orders/" + item.orderId}>주문 #{item.orderId}</Link>
              <span>{labels[item.status] ?? item.status}</span>
            </li>)}</ul> : <p className="text-sm text-muted">주문 내역이 없습니다.</p>}
          {(list.page > 0 || list.hasNext) && <nav className="mt-3 flex gap-3" aria-label="주문 페이지">
            <button className="shop-button" disabled={!list.page} onClick={() => setPage(list.page - 1)}>이전</button>
            <button className="shop-button" disabled={!list.hasNext} onClick={() => setPage(list.page + 1)}>다음</button>
          </nav>}
        </section>
      )}
      {order && order.orderId === orderId && (
        <div className="grid items-start gap-4 md:grid-cols-[7fr_3fr]">
          <div className="grid gap-4">
          <section className="shop-panel">
          <h2 className="border-b border-outline pb-3 font-bold">주문 #{order.orderId} · {labels[order.status] ?? order.status}</h2>
          {order.status === "PENDING_PAYMENT" && order.reservationExpiresAt && <p className="mt-2 text-sm text-muted">
            예약 만료 예정 {new Date(order.reservationExpiresAt).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" })}
          </p>}
          <ul className="mt-3 divide-y divide-outline">{order.items.map((line) =>
            <li className="flex justify-between gap-3 py-3 text-sm" key={line.externalItemId}>
              <span>{line.productName} · {line.skuId} × {line.quantity}</span>
              <span>{won.format(BigInt(line.paidAmount))}</span>
            </li>)}</ul>
          <p className="flex justify-between border-t border-outline pt-3 font-bold"><span>합계</span>
            {won.format(order.items.reduce((sum, line) => sum + BigInt(line.paidAmount), BigInt(0)))}
          </p>
          </section>
          {order.status === "SHIPPED" && <ReturnsPanel path={"orders/" + order.orderId + "/returns"} owner={memberId}
            items={order.items} canRequest={!!order.shippedAt && Date.now() - Date.parse(order.shippedAt) <= 7 * 86400000}
            onAccessError={onAuthError} />}
          </div>
          <aside className="shop-panel grid gap-3 text-sm">
            <h2 className="border-b border-outline pb-3 font-bold">주문 처리</h2>
            <p>{labels[order.status] ?? order.status}
              {order.integrationStatus === "REQUIRES_REVIEW" && " · 운영자 확인 필요"}</p>
            {order.shippedAt && <p className="text-muted">출고 {new Date(order.shippedAt).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" })}</p>}
            {order.status === "PENDING_PAYMENT" && <Link className="shop-button flex items-center justify-center" href={"/orders/" + orderId + "/checkout"}>모의 결제 화면</Link>}
            {["PENDING_PAYMENT", "CONFIRMED"].includes(order.status)
              && <button className="shop-link" disabled={busy} onClick={() => void cancel()}>주문 취소</button>}
            <button className="shop-link" disabled={busy} onClick={() => setRetry((value) => value + 1)}>주문 상태 확인</button>
          </aside>
        </div>
      )}
    </>
  );
}
