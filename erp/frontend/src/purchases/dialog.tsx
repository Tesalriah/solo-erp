"use client";

import { useEffect, useRef, useState } from "react";

import { CatalogNotice, Field, field, outlineButton, primaryButton } from "../catalog/controls";
import { actionLabels, type Action, type Draft, type PurchaseOrder, type ReceivableOrder, type Receipt } from "./api";

export type DialogMode =
  | { kind: "create" }
  | { kind: "edit"; order: PurchaseOrder }
  | { kind: "action"; order: PurchaseOrder; action: Action }
  | { kind: "receipt"; order: ReceivableOrder };

export function PurchaseDialog({ mode, location, busy, error, onClose, onDraft, onAction, onReceipt }: {
  mode: DialogMode;
  location?: string;
  busy: boolean;
  error?: { cause: unknown };
  onClose: () => void;
  onDraft: (draft: Draft) => void;
  onAction: (reason: string) => void;
  onReceipt: (items: Receipt["items"]) => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const next = useRef(mode.kind === "edit" ? mode.order.items.length : 1);
  const [lines, setLines] = useState(() => mode.kind === "edit"
    ? mode.order.items.map((item, index) => ({ id: index, sku: item.skuId, quantity: item.orderedQuantity, cost: item.unitCost }))
    : [{ id: 0, sku: "", quantity: 1, cost: "" }]);
  const [quantities, setQuantities] = useState<Record<string, string>>({});

  useEffect(() => { dialog.current?.showModal(); }, []);

  const drafting = mode.kind === "create" || mode.kind === "edit";
  const title = mode.kind === "action" ? actionLabels[mode.action] : mode.kind === "receipt"
    ? "입고 확정" : mode.kind === "edit" ? "발주 초안 수정" : "발주 작성";
  const available = mode.kind === "receipt" ? mode.order.items.filter((item) => item.remainingQuantity > 0) : [];

  return (
    <dialog ref={dialog} aria-labelledby="purchase-dialog-title" onCancel={(event) => { event.preventDefault(); onClose(); }}
      className="fixed inset-0 m-auto max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-2xl overflow-y-auto rounded-[10px] border border-outline bg-white p-5 text-ink shadow-lg backdrop:bg-ink/35">
      <header className="mb-4 flex items-center justify-between gap-3">
        <h2 id="purchase-dialog-title" className="text-lg font-bold">{title}</h2>
        <button type="button" className={outlineButton} disabled={busy} onClick={onClose}>닫기</button>
      </header>
      {error && <div className="mb-4"><CatalogNotice error={error.cause}
        duplicate="처리 가능한 상태와 수량을 다시 조회해 주세요."
        permission="이 발주 또는 입고를 처리할 권한이 없습니다." /></div>}
      <form onSubmit={(event) => {
        event.preventDefault();
        const data = new FormData(event.currentTarget);
        if (drafting) {
          onDraft({ supplierId: String(data.get("supplierId")).trim(), items: lines.map(({ id }) => ({
            skuId: String(data.get("sku-" + id)).trim(), quantity: Number(data.get("quantity-" + id)),
            unitCost: String(data.get("cost-" + id)).trim(),
          })) });
        } else if (mode.kind === "action") {
          onAction(String(data.get("reason") ?? "").trim());
        } else {
          onReceipt(available.flatMap((item) => {
            const quantity = Number(quantities[item.purchaseItemId] ?? 0);
            return quantity > 0 ? [{ purchaseItemId: item.purchaseItemId, quantity }] : [];
          }));
        }
      }}>
        <fieldset disabled={busy} className="grid gap-4">
          {drafting && <>
            <Field label="거래처 ID">
              <input name="supplierId" required maxLength={19} pattern="[1-9][0-9]{0,18}" inputMode="numeric"
                defaultValue={mode.kind === "edit" ? mode.order.supplierId : ""} className={field + " sm:max-w-xs"} />
            </Field>
            <div className="grid gap-3">
              {lines.map((line, index) => (
                <div key={line.id} className="grid grid-cols-2 items-end gap-2 rounded-[7px] border border-outline p-2 sm:grid-cols-[2fr_1fr_1fr_auto]">
                  <Field label={"SKU " + (index + 1)}><input name={"sku-" + line.id} required maxLength={64}
                    pattern={"[A-Za-z0-9_\\-]+"} defaultValue={line.sku} className={field} /></Field>
                  <Field label="발주량"><input name={"quantity-" + line.id} type="number" min={1} max={2147483647}
                    required defaultValue={line.quantity} className={field} /></Field>
                  <Field label="매입단가"><input name={"cost-" + line.id} inputMode="numeric" pattern="0|[1-9][0-9]{0,14}"
                    maxLength={15} required defaultValue={line.cost} className={field} /></Field>
                  <button type="button" className={outlineButton} disabled={lines.length === 1}
                    onClick={() => setLines((current) => current.filter((item) => item.id !== line.id))}>품목 제거</button>
                </div>
              ))}
            </div>
            <button type="button" className={outlineButton + " justify-self-start"} disabled={lines.length >= 100}
              onClick={() => { const id = next.current++; setLines((current) => [...current, { id, sku: "", quantity: 1, cost: "" }]); }}>
              품목 추가
            </button>
          </>}
          {mode.kind === "action" && <>
            <p className="text-sm break-words">{mode.order.purchaseOrderId}</p>
            {mode.action === "CANCEL_REMAINDER" && <p className="text-xs text-muted">이미 확정된 입고량은 유지하고 남은 수량을 취소합니다.</p>}
            <Field label="처리 사유"><textarea name="reason" maxLength={512} rows={3} className={field} /></Field>
          </>}
          {mode.kind === "receipt" && <>
            <p className="text-sm break-words">{mode.order.purchaseOrderId} · {location}</p>
            <button type="button" className={outlineButton + " justify-self-start"} onClick={() => setQuantities(Object.fromEntries(
              available.map((item) => [item.purchaseItemId, String(item.remainingQuantity)])))}>전량 입력</button>
            {available.map((item) => (
              <Field key={item.purchaseItemId} label={item.skuId + " · 입고 가능 " + item.remainingQuantity}>
                <input type="number" min={0} max={item.remainingQuantity} step={1} className={field}
                  value={quantities[item.purchaseItemId] ?? ""} onChange={(event) => setQuantities({ ...quantities,
                    [item.purchaseItemId]: event.target.value })} />
              </Field>
            ))}
          </>}
          <div className="flex justify-end gap-2">
            <button type="button" className={outlineButton} onClick={onClose}>닫기</button>
            <button type="submit" className={primaryButton}
              disabled={mode.kind === "receipt" && !available.some((item) => Number(quantities[item.purchaseItemId]) > 0)}>
              {busy ? "처리 중…" : drafting ? "저장" : title}
            </button>
          </div>
        </fieldset>
      </form>
    </dialog>
  );
}
