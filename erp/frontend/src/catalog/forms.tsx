import type { FormEvent } from "react";

import type { Product, ProductFields, Reference, Sku, SkuFields } from "./api";
import { Field, field, outlineButton, primaryButton } from "./controls";

type Actions = { pending: boolean; onBack: () => void };

function submitData(event: FormEvent<HTMLFormElement>) {
  event.preventDefault();
  return new FormData(event.currentTarget);
}

function value(data: FormData, key: string) {
  return String(data.get(key) ?? "").trim();
}

function FormActions({ pending, onBack }: Actions) {
  return (
    <div className="mt-1 flex flex-wrap justify-end gap-2">
      <button type="button" className={outlineButton} disabled={pending} onClick={onBack}>취소</button>
      <button type="submit" className={primaryButton} disabled={pending}>{pending ? "저장 중…" : "저장"}</button>
    </div>
  );
}

export function ReferenceOptions({ items, selected }: { items: Reference[]; selected?: string | null }) {
  return items.filter((item) => item.active || item.id === selected).map((item) => (
    <option value={item.id} key={item.id}>{item.name}{!item.active && " (비활성)"}</option>
  ));
}

export function ProductForm({ product, categories, seasons, pending, onBack, onSave }: Actions & {
  product?: Product;
  categories: Reference[];
  seasons: Reference[];
  onSave: (data: ProductFields & { active: boolean }) => void;
}) {
  return (
    <form className="grid gap-4" onSubmit={(event) => {
      const data = submitData(event);
      onSave({ name: value(data, "name"), categoryId: value(data, "categoryId"),
        seasonId: value(data, "seasonId") || null, active: data.get("active") !== "false" });
    }}>
      <Field label="상품명">
        <input name="name" className={field} required maxLength={160} pattern=".*\S.*" defaultValue={product?.name} />
      </Field>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="카테고리">
          <select name="categoryId" className={field} required defaultValue={product?.categoryId ?? ""}>
            <option value="">카테고리 선택</option>
            <ReferenceOptions items={categories} selected={product?.categoryId} />
          </select>
        </Field>
        <Field label="시즌">
          <select name="seasonId" className={field} defaultValue={product?.seasonId ?? ""}>
            <option value="">시즌 없음</option>
            <ReferenceOptions items={seasons} selected={product?.seasonId} />
          </select>
        </Field>
      </div>
      {product && <StatusField active={product.active} />}
      <FormActions pending={pending} onBack={onBack} />
    </form>
  );
}

export function SkuForm({ sku, productName, pending, onBack, onSave }: Actions & {
  sku?: Sku;
  productName: string;
  onSave: (data: SkuFields & Pick<Sku, "color" | "size" | "active">) => void;
}) {
  return (
    <form className="grid gap-4" onSubmit={(event) => {
      const data = submitData(event);
      onSave({ color: value(data, "color"), size: value(data, "size"), barcode: value(data, "barcode") || null,
        purchaseCost: value(data, "purchaseCost"), basePrice: value(data, "basePrice"), active: data.get("active") !== "false" });
    }}>
      <p className="text-sm text-muted break-words">{productName}</p>
      {sku && <Field label="SKU 코드"><input className={field + " bg-dashboard-table"} readOnly value={sku.skuId} /></Field>}
      <div className="grid grid-cols-2 gap-3">
        <Field label="색상">
          <input name="color" className={field} required maxLength={160} pattern=".*\S.*" defaultValue={sku?.color} readOnly={!!sku} />
        </Field>
        <Field label="사이즈">
          <input name="size" className={field} required maxLength={160} pattern=".*\S.*" defaultValue={sku?.size} readOnly={!!sku} />
        </Field>
      </div>
      <Field label="바코드">
        <input name="barcode" className={field} maxLength={64} defaultValue={sku?.barcode ?? ""} />
      </Field>
      <div className="grid grid-cols-2 gap-3">
        <Field label="매입단가 (원)">
          <input name="purchaseCost" className={field} required inputMode="numeric" maxLength={15}
            pattern="0|[1-9][0-9]{0,14}" defaultValue={sku?.purchaseCost} />
        </Field>
        <Field label="기준가격 (원)">
          <input name="basePrice" className={field} required inputMode="numeric" maxLength={15}
            pattern="0|[1-9][0-9]{0,14}" defaultValue={sku?.basePrice} />
        </Field>
      </div>
      {sku && <StatusField active={sku.active} />}
      <FormActions pending={pending} onBack={onBack} />
    </form>
  );
}

export function ReferenceForm({ reference, label, pending, onBack, onSave }: Actions & {
  reference?: Reference;
  label: string;
  onSave: (data: Pick<Reference, "code" | "name" | "active">) => void;
}) {
  return (
    <form className="grid gap-4" onSubmit={(event) => {
      const data = submitData(event);
      onSave({ code: value(data, "code"), name: value(data, "name"), active: data.get("active") !== "false" });
    }}>
      <Field label={label + " 코드"}>
        <input name="code" className={field} required maxLength={64} pattern={"[A-Za-z0-9_\\-]+"}
          readOnly={!!reference} defaultValue={reference?.code} />
      </Field>
      <Field label={label + " 이름"}>
        <input name="name" className={field} required maxLength={160} pattern=".*\S.*" defaultValue={reference?.name} />
      </Field>
      {reference && <StatusField active={reference.active} />}
      <FormActions pending={pending} onBack={onBack} />
    </form>
  );
}

function StatusField({ active }: { active: boolean }) {
  return (
    <Field label="상태">
      <select name="active" className={field} defaultValue={String(active)}>
        <option value="true">활성</option>
        <option value="false">비활성</option>
      </select>
    </Field>
  );
}
