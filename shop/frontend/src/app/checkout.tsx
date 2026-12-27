"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { explain, json, shop, ShopError, won, type Order, type Page } from "./shop-api";

type Payment = { paymentId: string; status: string; amount: string };
const time = new Intl.DateTimeFormat("ko-KR", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Seoul" });

export function Checkout({ orderId, memberId, onAuthError }: {
  orderId: string; memberId: string; onAuthError: (error: unknown) => boolean;
}) {
  const path = "orders/" + orderId;
  const storageKey = "shop-payment:" + memberId + ":" + orderId;
  const [order, setOrder] = useState<Order>();
  const [payment, setPayment] = useState<Payment>();
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [reload, setReload] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    const options = { signal: controller.signal };
    setError("");
    void Promise.all([shop<Order>(path, options), shop<Page<Payment>>(path + "/payments", options)]).then(([next, payments]) => {
      if (controller.signal.aborted) return;
      setOrder(next);
      setPayment(payments.items[0]);
    }).catch((cause) => {
      if (!controller.signal.aborted && !onAuthError(cause)) setError(explain(cause));
    });
    return () => controller.abort();
  }, [path, reload, onAuthError]);

  async function pay() {
    if (busy || !order || order.status !== "PENDING_PAYMENT" || payment) return;
    setBusy(true);
    setError("");
    // 응답 유실 후에는 보관한 결제 참조로 결과를 읽고 동일 키로만 재요청한다.
    const previous = sessionStorage.getItem(storageKey);
    const key = previous ?? crypto.randomUUID();
    sessionStorage.setItem(storageKey, key);
    try {
      const existing = previous
        ? (await shop<Page<Payment>>(path + "/payments?clientPaymentId=" + encodeURIComponent(key))).items[0] : undefined;
      const saved = existing ?? await shop<Payment>(path + "/payments", json("POST", { clientPaymentId: key }, key));
      setPayment(saved);
      setOrder(await shop<Order>(path));
    } catch (cause) {
      if (!onAuthError(cause)) {
        setError(cause instanceof ShopError && cause.code === "RESERVATION_EXPIRED"
          ? "재고 예약이 만료됐습니다. 주문 상세에서 상태를 확인해 주세요." : explain(cause));
      }
    } finally { setBusy(false); }
  }

  const confirmed = order?.status === "CONFIRMED" || order?.status === "SHIPPED";
  const total = order?.items.reduce((sum, line) => sum + BigInt(line.paidAmount), BigInt(0));
  const expired = !!order?.reservationExpiresAt && Date.parse(order.reservationExpiresAt) <= Date.now();
  return (
    <>
      <h1 className="text-[26px] font-bold">{confirmed || payment ? "결제 결과" : "모의 결제"}</h1>
      <p className="mb-4 mt-1 text-sm text-muted">주문 #{orderId} · 재고 예약 및 결제 확인</p>
      {error && <p role="alert" className="shop-panel mb-4 border-red-200 text-sm text-red-800">{error}</p>}
      {!order && !error && <p role="status" className="text-sm text-muted">주문을 확인하고 있습니다.</p>}
      {order && <>
        <div role="status" className={"mb-4 rounded-lg border p-3 text-sm " + (confirmed ? "border-green-200 bg-green-50 text-green-950" : "border-outline bg-brand-soft")}>
          {order.integrationStatus === "REQUIRES_REVIEW" ? "운영자 확인 필요"
            : confirmed ? "모의 결제와 ERP 주문 확정이 완료됐습니다."
            : order.status === "CANCELLED" ? "취소된 주문입니다."
            : order.status === "CANCEL_PENDING" ? "주문 취소를 처리하고 있습니다."
            : payment ? "모의 결제가 기록됐습니다. ERP 반영 상태를 확인해 주세요."
            : expired ? "재고 예약 기간이 지났습니다."
            : "재고 예약 완료 · 결제 대기"}
        </div>
        <div className="grid items-start gap-4 md:grid-cols-[7fr_3fr]">
          <section className="shop-panel">
            <h2 className="mb-3 text-sm font-bold">주문 품목</h2>
            <ul className="divide-y divide-outline border-t border-outline">
              {order.items.map((line) => <li className="flex justify-between gap-2 py-3 text-sm" key={line.externalItemId}>
                <span>{line.productName} · {line.skuId} × {line.quantity}</span><span>{won.format(BigInt(line.paidAmount))}</span>
              </li>)}
            </ul>
          </section>
          <aside className="shop-panel grid gap-3 text-sm">
            <h2 className="font-bold">결제 요약</h2>
            {!confirmed && !payment && order.status === "PENDING_PAYMENT" && order.reservationExpiresAt && <p className="text-muted">
              예약 만료 {time.format(new Date(order.reservationExpiresAt))}
            </p>}
            {payment && <p>결제 번호 #{payment.paymentId} · {won.format(BigInt(payment.amount))}</p>}
            <p className="flex justify-between border-t border-outline pt-3 font-bold"><span>합계</span>{won.format(total ?? BigInt(0))}</p>
            {order.status === "PENDING_PAYMENT" && !payment && !expired && <button className="shop-button" disabled={busy} onClick={() => void pay()}>모의 결제</button>}
            <button className="shop-link" disabled={busy} onClick={() => setReload((value) => value + 1)}>결제 상태 확인</button>
          </aside>
        </div>
      </>}
      {!order && error && <button className="shop-button mb-4" onClick={() => setReload((value) => value + 1)}>다시 조회</button>}
      <Link className="shop-link mt-4 inline-block text-sm" href={"/orders/" + orderId}>주문 상세</Link>
    </>
  );
}
