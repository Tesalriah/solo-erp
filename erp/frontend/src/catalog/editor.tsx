"use client";

import { useEffect, useRef, useState } from "react";

import {
  createProduct, createReference, createSku, getProduct, getReference, updateProduct, updateReference, updateSku,
  type Product, type Reference, type ReferenceKind, type Sku,
} from "./api";
import { CatalogNotice, formatWon, outlineButton, primaryButton, textLink } from "./controls";
import { ProductForm, ReferenceForm, SkuForm } from "./forms";

export type References = Record<Exclude<ReferenceKind, "suppliers">, Reference[]>;

export type EditorView =
  | { kind: "read-product"; id: string; skuId?: string }
  | { kind: "product"; product: Product }
  | { kind: "product-form"; product?: Product }
  | { kind: "sku-form"; product: Product; sku?: Sku }
  | { kind: "references"; resource: keyof References }
  | { kind: "read-reference"; resource: ReferenceKind; id: string }
  | { kind: "supplier"; item: Reference }
  | { kind: "reference-form"; resource: ReferenceKind; item?: Reference };

export const referenceLabels: Record<ReferenceKind, string> = { categories: "카테고리", seasons: "시즌", suppliers: "거래처" };

function title(view: EditorView | null) {
  if (!view) return "";
  switch (view.kind) {
    case "product": case "read-product": return "상품 상세";
    case "product-form": return view.product ? "상품 수정" : "상품 등록";
    case "sku-form": return view.sku ? "SKU 수정" : "SKU 등록";
    case "references": return referenceLabels[view.resource] + " 관리";
    case "supplier": return "거래처 상세";
    case "read-reference": return referenceLabels[view.resource] + " 상세";
    case "reference-form": return referenceLabels[view.resource] + (view.item ? " 수정" : " 등록");
  }
}

function changed<T extends object>(original: NoInfer<T>, input: T): Partial<T> {
  // 편집한 필드만 보내므로 편집하는 동안 다른 직원이 바꾼 무관한 값은 유지된다.
  return Object.fromEntries(Object.entries(input).filter(([key, value]) => original[key as keyof T] !== value)) as Partial<T>;
}

export function CatalogEditor({ view, references, onChange, onSaved }: {
  view: EditorView | null;
  references: References;
  onChange: (view: EditorView | null) => void;
  onSaved: (kind: "products" | ReferenceKind) => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const submitting = useRef(false);
  const [pending, setPending] = useState(false);
  const [failure, setFailure] = useState<{ error: unknown; duplicate?: string } | null>(null);
  const [retry, setRetry] = useState(0);
  const isOpen = view !== null;
  const isReading = view?.kind === "read-product" || view?.kind === "read-reference";

  useEffect(() => {
    const element = dialog.current;
    if (!element) return;
    if (isOpen && !element.open) element.showModal();
    if (!isOpen && element.open) element.close();
  }, [isOpen]);

  useEffect(() => {
    if (view?.kind !== "read-product" && view?.kind !== "read-reference") return;
    const controller = new AbortController();
    const read = async (): Promise<EditorView> => {
      if (view.kind === "read-product") {
        const product = await getProduct(view.id, controller.signal);
        const sku = product.skus.find((item) => item.skuId === view.skuId);
        return sku ? { kind: "sku-form", product, sku } : { kind: "product", product };
      }
      const item = await getReference(view.resource, view.id, controller.signal);
      return view.resource === "suppliers" ? { kind: "supplier", item } : { kind: "reference-form", resource: view.resource, item };
    };
    read().then((next) => {
      if (!controller.signal.aborted) onChange(next);
    }).catch((error: unknown) => {
      if (!controller.signal.aborted) setFailure({ error });
    });
    return () => controller.abort();
  }, [view, retry, onChange]);

  function change(next: EditorView | null) {
    setFailure(null);
    onChange(next);
  }

  async function save(kind: "products" | ReferenceKind, operation: () => Promise<EditorView>, duplicate?: string) {
    // 응답이 오기 전에는 같은 변경을 다시 보내거나 입력 창을 닫지 않는다.
    if (submitting.current) return;
    submitting.current = true;
    setPending(true);
    setFailure(null);
    try {
      const next = await operation();
      onSaved(kind);
      change(next);
    } catch (error) {
      setFailure({ error, duplicate });
    } finally {
      submitting.current = false;
      setPending(false);
    }
  }

  const close = () => { if (!submitting.current) change(null); };
  const refName = (resource: keyof References, id: string | null) =>
    references[resource].find((entry) => entry.id === id)?.name ?? (id === null ? "없음" : id);

  return (
    <dialog ref={dialog} aria-labelledby="catalog-editor-title"
      onCancel={(event) => { event.preventDefault(); close(); }}
      className="fixed inset-0 m-auto max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-xl overflow-y-auto rounded-[10px] border border-outline bg-white p-5 text-ink shadow-lg backdrop:bg-ink/35">
      <header className="mb-4 flex items-center justify-between gap-2">
        <h2 id="catalog-editor-title" className="text-lg font-bold">{title(view)}</h2>
        <button type="button" className={outlineButton} disabled={pending} onClick={close}>닫기</button>
      </header>
      {failure && <div className="mb-4"><CatalogNotice error={failure.error} duplicate={failure.duplicate}
        retry={isReading ? () => { setFailure(null); setRetry((now) => now + 1); } : undefined} /></div>}
      {isReading && !failure && <p role="status" className="text-sm text-muted">기준정보를 불러오는 중…</p>}
      {view?.kind === "product" && (
        <div className="grid gap-4 text-sm">
          <dl className="grid grid-cols-2 gap-3 rounded-[7px] border border-outline p-3">
            <div className="col-span-2"><dt className="text-xs text-muted">상품명</dt><dd className="font-bold break-words">{view.product.name}</dd></div>
            <div><dt className="text-xs text-muted">카테고리</dt><dd>{refName("categories", view.product.categoryId)}</dd></div>
            <div><dt className="text-xs text-muted">시즌</dt><dd>{refName("seasons", view.product.seasonId)}</dd></div>
            <div><dt className="text-xs text-muted">상태</dt><dd>{view.product.active ? "활성" : "비활성"}</dd></div>
          </dl>
          <section aria-label="등록 SKU">
            <div className="mb-2 flex items-center justify-between gap-2">
              <h3 className="font-bold">등록 SKU</h3>
              <button type="button" className={outlineButton}
                onClick={() => change({ kind: "sku-form", product: view.product })}>SKU 등록</button>
            </div>
            {view.product.skus.length ? (
              <ul className="divide-y divide-outline rounded-[7px] border border-outline">
                {view.product.skus.map((sku) => (
                  <li key={sku.skuId} className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-2 p-3">
                    <div className="min-w-0 text-xs">
                      <p className="font-bold break-all">{sku.skuId}</p>
                      <p className="mt-1 break-words text-muted">{sku.color} · {sku.size} · {sku.barcode ?? "바코드 없음"}</p>
                      <p className="mt-1 break-words">매입 {formatWon(sku.purchaseCost)} · 기준 {formatWon(sku.basePrice)} · {sku.active ? "활성" : "비활성"}</p>
                    </div>
                    <button type="button" className={outlineButton} aria-label={"SKU 수정 " + sku.skuId}
                      onClick={() => change({ kind: "sku-form", product: view.product, sku })}>수정</button>
                  </li>
                ))}
              </ul>
            ) : <p className="rounded-[7px] border border-outline p-3 text-xs text-muted">등록된 SKU가 없습니다.</p>}
          </section>
          <div className="flex justify-end">
            <button type="button" className={primaryButton}
              onClick={() => change({ kind: "product-form", product: view.product })}>상품 수정</button>
          </div>
        </div>
      )}
      {view?.kind === "product-form" && <ProductForm product={view.product} pending={pending}
        categories={references.categories} seasons={references.seasons}
        onBack={() => change(view.product ? { kind: "product", product: view.product } : null)}
        onSave={(data) => void save("products", async () => {
          const { active, ...initial } = data;
          const product = view.product ? await updateProduct(view.product.productId, changed(view.product, data)) : await createProduct(initial);
          return { kind: "product", product };
        })} />}
      {view?.kind === "sku-form" && <SkuForm sku={view.sku} productName={view.product.name} pending={pending}
        onBack={() => change({ kind: "product", product: view.product })}
        onSave={(data) => void save("products", async () => {
          const { active, color, size, ...fields } = data;
          const sku = view.sku ? await updateSku(view.sku.skuId, changed(view.sku, { ...fields, active }))
            : await createSku(view.product.productId, { ...fields, color, size });
          // 저장 응답으로 상세를 갱신해 조회가 지연돼도 저장 성공 여부가 모호해지지 않는다.
          const skus = view.sku ? view.product.skus.map((item) => item.skuId === sku.skuId ? sku : item)
            : [...view.product.skus, sku];
          return { kind: "product", product: { ...view.product, skus } };
        }, "이미 등록된 바코드입니다.")} />}
      {view?.kind === "references" && (
        <section aria-label={referenceLabels[view.resource] + " 목록"}>
          <div className="mb-3 flex justify-end">
            <button type="button" className={primaryButton}
              onClick={() => change({ kind: "reference-form", resource: view.resource })}>{referenceLabels[view.resource]} 등록</button>
          </div>
          <ul className="divide-y divide-outline rounded-[7px] border border-outline text-xs">
            {references[view.resource].map((item) => (
              <li key={item.id} className="grid grid-cols-[minmax(0,1fr)_auto] gap-3 p-3">
                <button type="button" className={textLink} onClick={() =>
                  change({ kind: "read-reference", resource: view.resource, id: item.id })}>
                  {item.name} · {item.code}
                </button>
                <span className="text-muted">{item.active ? "활성" : "비활성"}</span>
              </li>
            ))}
            {!references[view.resource].length && <li className="p-3 text-muted">등록된 항목이 없습니다.</li>}
          </ul>
        </section>
      )}
      {view?.kind === "supplier" && (
        <div className="grid gap-4 text-sm">
          <dl className="grid gap-3 rounded-[7px] border border-outline p-3 sm:grid-cols-2">
            <div className="sm:col-span-2">
              <dt className="text-xs text-muted">거래처 이름</dt><dd className="font-bold break-words">{view.item.name}</dd>
            </div>
            <div><dt className="text-xs text-muted">거래처 코드</dt><dd className="break-all">{view.item.code}</dd></div>
            <div><dt className="text-xs text-muted">상태</dt><dd>{view.item.active ? "활성" : "비활성"}</dd></div>
          </dl>
          <div className="flex justify-end">
            <button type="button" className={primaryButton}
              onClick={() => change({ kind: "reference-form", resource: "suppliers", item: view.item })}>거래처 수정</button>
          </div>
        </div>
      )}
      {view?.kind === "reference-form" && (
        <ReferenceForm reference={view.item} label={referenceLabels[view.resource]} pending={pending}
          onBack={() => {
            if (view.resource === "suppliers") change(view.item ? { kind: "supplier", item: view.item } : null);
            else change({ kind: "references", resource: view.resource });
          }}
          onSave={(data) => void save(view.resource, async () => {
            const item = view.item
              ? await updateReference(view.resource, view.item.id, changed(view.item, { name: data.name, active: data.active }))
              : await createReference(view.resource, { code: data.code, name: data.name });
            return view.resource === "suppliers" ? { kind: "supplier", item } : { kind: "references", resource: view.resource };
          }, view.resource === "suppliers" ? "이미 등록된 거래처 코드입니다." : "이미 등록된 기준정보 코드입니다.")} />
      )}
    </dialog>
  );
}
