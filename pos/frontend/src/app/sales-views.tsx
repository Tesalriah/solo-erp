"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import { pos, PosError, posConnectionMessage, saleCommand, type Session } from "./pos-api";
import { ReturnsPanel } from "./returns-panel";
import { completed, dateTime, saleLabels, won, type Page, type Receipt, type Sale, type SaleLine } from "./sale-types";

type AccessError = (error: unknown) => void;
const time = (value: string) => dateTime.format(new Date(value));

function usePosResource<T>(path: string, onAccessError: AccessError) {
  const [result, setResult] = useState<T>();
  const [error, setError] = useState("");
  const [version, setVersion] = useState(0);
  useEffect(() => {
    const request = new AbortController();
    setResult(undefined);
    setError("");
    void pos<T>(path, { signal: request.signal }).then((value) => {
      if (!request.signal.aborted) setResult(value);
    }).catch((cause) => {
      if (request.signal.aborted) return;
      if (cause instanceof PosError && [401, 403].includes(cause.status)) onAccessError(cause);
      setError(cause instanceof PosError && cause.status === 404
        ? "현재 매장에서 조회할 수 없는 거래입니다." : posConnectionMessage(cause) ?? "거래를 불러오지 못했습니다.");
    });
    return () => request.abort();
  }, [path, onAccessError, version]);
  return { result, error, refresh: () => setVersion((value) => value + 1) };
}

const panelClass = "overflow-hidden rounded-lg border border-outline bg-white";
const headerCell = "px-4 py-2";
function PosLines({ title, items }: { title: string; items: SaleLine[] }) {
  return (
    <section className={panelClass}>
      <h2 className="border-b border-outline px-4 py-3 text-sm font-bold">{title}</h2>
      <table className="w-full text-left text-sm">
        <thead className="bg-[#f1f4f9] text-muted"><tr>
          <th scope="col" className={headerCell}>상품</th>
          <th scope="col" className={headerCell}>수량</th>
          <th scope="col" className={headerCell}>결제액</th>
        </tr></thead>
        <tbody>{items.map((line) => <tr className="border-t border-outline" key={line.externalItemId}>
          <td className={headerCell}>{line.productName}<span className="ml-2 text-xs text-muted">{line.skuId}</span></td>
          <td className={headerCell}>{line.quantity}</td><td className={headerCell}>{won.format(BigInt(line.paidAmount))}</td>
        </tr>)}</tbody>
      </table>
    </section>
  );
}

function Loading({ error, refresh }: { error: string; refresh: () => void }) {
  return error ? <p className="mt-4 text-sm text-red-800" role="alert">{error} <button className="underline" onClick={refresh}>다시 조회</button></p>
    : <p className="mt-4 text-sm text-muted" role="status">불러오는 중입니다.</p>;
}

export function SalesHistory({ onAccessError }: { onAccessError: AccessError }) {
  const [reference, setReference] = useState("");
  const [status, setStatus] = useState("");
  const [search, setSearch] = useState({ reference: "", status: "", page: 0 });
  const query = new URLSearchParams({ page: String(search.page), size: "15" });
  if (search.reference) query.set("clientSaleId", search.reference);
  if (search.status) query.set("status", search.status);
  const { result, error, refresh } = usePosResource<Page<Sale>>("sales?" + query, onAccessError);
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setSearch({ reference: reference.trim(), status, page: 0 });
  }

  return (
    <main className="mx-auto max-w-[1140px] px-6 py-7">
      <h1 className="text-[26px] font-bold">매장 거래 · 취소 · 반품</h1>
      <p className="mt-1 text-sm text-muted">현재 매장에서 처리한 거래를 조회합니다.</p>
      <form className="my-4 flex flex-wrap gap-2" onSubmit={submit}>
        <input className="pos-input" aria-label="판매 요청 ID" placeholder="판매 요청 ID" value={reference} maxLength={64} onChange={(event) => setReference(event.target.value)} />
        <select className="pos-input" aria-label="판매 상태" value={status} onChange={(event) => setStatus(event.target.value)}>
          <option value="">전체 상태</option>
          {Object.entries(saleLabels).map(([value, label]) => <option value={value} key={value}>{label}</option>)}
        </select>
        <button className="pos-button">조회</button>
      </form>
      {!result ? <Loading error={error} refresh={refresh} /> : (
        <section className={panelClass}>
          <h2 className="px-4 py-3 text-sm font-bold">매장 거래 목록</h2>
          <table className="w-full text-left text-sm">
            <thead className="bg-[#f1f4f9] text-muted"><tr>
              <th scope="col" className={headerCell}>판매 번호</th><th scope="col" className={headerCell}>상태</th>
              <th scope="col" className={headerCell}>결제액</th><th scope="col" className={headerCell}>완료 시각</th>
            </tr></thead>
            <tbody>
              {result.items.map((sale) => <tr key={sale.saleId} className="border-t border-outline">
                <td className={headerCell}><Link className="font-semibold text-brand underline" href={"/sales/" + sale.saleId}>판매 #{sale.saleId}</Link></td>
                <td className={headerCell}>{sale.integrationStatus === "REQUIRES_REVIEW" ? "운영자 확인 필요" : saleLabels[sale.status] ?? sale.status}</td>
                <td className={headerCell}>{won.format(sale.items.reduce((sum, line) => sum + BigInt(line.paidAmount), BigInt(0)))}</td>
                <td className={headerCell}>{sale.completedAt ? time(sale.completedAt) : "—"}</td>
              </tr>)}
              {!result.items.length && <tr><td colSpan={4} className="p-4 text-muted">조회된 거래가 없습니다.</td></tr>}
            </tbody>
          </table>
          {(result.page > 0 || result.hasNext) && <nav className="flex justify-between gap-3 border-t border-outline p-3" aria-label="거래 페이지">
            <button className="pos-button" disabled={!result.page} onClick={() => setSearch({ ...search, page: result.page - 1 })}>이전</button>
            <button className="pos-button" disabled={!result.hasNext} onClick={() => setSearch({ ...search, page: result.page + 1 })}>다음</button>
          </nav>}
        </section>
      )}
    </main>
  );
}

export function SaleDetails({ saleId, session, onAccessError }: { saleId: string; session: Session; onAccessError: AccessError }) {
  const path = "sales/" + saleId;
  const { result: sale, error, refresh } = usePosResource<Sale>(path, onAccessError);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState("");
  const router = useRouter();
  async function act(action: "payments" | "cancellations") {
    if (!sale || busy) return;
    const payment = action === "payments";
    const key = (payment ? "pay-" : "cancel-") + sale.clientSaleId;
    setBusy(true);
    setNotice("");
    try {
      await saleCommand(path + "/" + action, key, payment ? { clientPaymentId: key } : {});
      const current = await pos<Sale>(path);
      if (completed(current)) router.push("/sales/" + saleId + "/receipt");
      else refresh();
    } catch (cause) {
      if (cause instanceof PosError && [401, 403].includes(cause.status)) onAccessError(cause);
      const connection = posConnectionMessage(cause);
      setNotice(connection ?? "거래 결과를 확인하지 못했습니다. 상태를 조회한 뒤 다시 시도해 주세요.");
      if (!connection) refresh();
    } finally { setBusy(false); }
  }

  return (
    <main className="mx-auto max-w-[1140px] px-6 py-7">
      <h1 className="text-[26px] font-bold">매장 거래 상세</h1>
      <Link className="my-3 inline-block text-sm text-brand underline" href="/sales">매장 거래 목록</Link>
      {!sale ? <Loading error={error} refresh={refresh} /> : (
        <div className="grid items-start gap-4 md:grid-cols-[7fr_3fr]">
          <div className="grid gap-4">
            <PosLines title="판매 품목" items={sale.items} />
            {(sale.status === "COMPLETED") && <ReturnsPanel path={path + "/returns"} owner={session.storeId + ":" + session.employeeId}
              items={sale.items} canRequest={!!sale.completedAt && Date.now() - Date.parse(sale.completedAt) <= 7 * 86400000}
              onAccessError={onAccessError} />}
          </div>
          <aside className="grid gap-3 rounded-lg border border-outline bg-white p-4 text-sm">
            <h2 className="font-bold">판매 #{sale.saleId}</h2>
            <p role="status">{saleLabels[sale.status] ?? sale.status}{sale.integrationStatus === "REQUIRES_REVIEW" && " · 운영자 확인 필요"}</p>
            {notice && <p role="alert" className="text-red-800">{notice}</p>}
            {completed(sale) && <Link className="pos-button flex items-center justify-center" href={"/sales/" + saleId + "/receipt"}>영수증 보기</Link>}
            {sale.status === "PENDING_PAYMENT" && <>
              <button className="pos-button" disabled={busy} onClick={() => void act("payments")}>모의 결제</button>
              <button className="cursor-pointer text-brand underline" disabled={busy} onClick={() => void act("cancellations")}>판매 취소</button>
            </>}
            <button className="cursor-pointer text-brand underline" disabled={busy} onClick={refresh}>판매 상태 확인</button>
          </aside>
        </div>
      )}
    </main>
  );
}

export function ReceiptView({ saleId, location, onAccessError }: { saleId: string; location: string; onAccessError: AccessError }) {
  const { result: receipt, error, refresh } = usePosResource<Receipt>("sales/" + saleId + "/receipt", onAccessError);
  return (
    <main className="mx-auto max-w-[1140px] px-6 py-7">
      <h1 className="text-[26px] font-bold">{receipt ? "판매 완료" : "판매 영수증"}</h1>
      <p className="mt-1 text-sm text-muted">POS-{saleId} · 영수증</p>
      {!receipt ? <Loading error={error} refresh={refresh} /> : (
        <>
          <div role="status" className="my-4 rounded-lg border border-green-200 bg-[#e7f4ee] px-4 py-3 text-sm text-green-950">
            <p className="font-bold">판매 완료</p><p className="mt-1">ERP 재고 반영과 판매 완료가 확인됐습니다.</p>
          </div>
          <div className="grid items-start gap-4 md:grid-cols-[7fr_3fr]">
            <PosLines title="영수증 품목" items={receipt.items} />
            <aside className={panelClass}>
              <h2 className="border-b border-outline px-4 py-3 text-sm font-bold">영수증</h2>
              <div className="grid gap-3 p-4 text-sm">
                <dl className="grid grid-cols-[auto_1fr] gap-3">
                  <dt className="text-muted">영수증 번호</dt><dd className="text-right font-semibold">{receipt.receiptNumber}</dd>
                  <dt className="text-muted">판매 매장</dt><dd className="text-right font-semibold">{location}</dd>
                  <dt className="text-muted">판매 시각</dt><dd className="text-right">{time(receipt.completedAt)}</dd>
                  <dt className="border-t border-outline pt-3 font-bold">합계</dt>
                  <dd className="border-t border-outline pt-2 text-right text-xl font-bold">{won.format(BigInt(receipt.paidAmount))}</dd>
                </dl>
                <button className="pos-button print:hidden" onClick={() => window.print()}>영수증 인쇄</button>
              </div>
            </aside>
          </div>
        </>
      )}
      <div className="mt-4 flex gap-4 text-sm print:hidden">
        <Link className="text-brand underline" href={"/sales/" + saleId}>거래 상세</Link>
        <Link className="text-brand underline" href="/">새 판매</Link>
      </div>
    </main>
  );
}
