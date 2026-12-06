import type { Product, Sku } from "./api";
import { formatWon, textLink } from "./controls";

export type ProductRow = { product: Product; sku?: Sku };

export function rowKey({ product, sku }: ProductRow) {
  return sku?.skuId ?? product.productId;
}

export function ProductTable({ rows, prices, selected, onOpen }: {
  rows: ProductRow[];
  prices: boolean;
  selected?: string;
  onOpen: (row: ProductRow) => void;
}) {
  return (
    <div className="overflow-x-auto" tabIndex={0} aria-label="등록 상품 표">
      <table className="w-full min-w-[640px] table-fixed text-left text-xs leading-[17.4px]">
        <colgroup><col className="w-[39%]" /><col className="w-[19%]" /><col className="w-[14%]" />
          <col className="w-[15%]" /><col className="w-[13%]" /></colgroup>
        <thead className="border-y border-dashboard-row bg-dashboard-table text-dashboard-menu">
          <tr>
            {["상품 / SKU", "색상 · 사이즈", "매입단가", "기준가격", "상태"].map((label) => (
              <th key={label} scope="col" className="px-[13px] py-[10px] font-bold">{label}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => {
            const { product, sku } = row;
            const key = rowKey(row);
            return (
              <tr key={key} className={"border-b border-dashboard-row last:border-b-0" + (key === selected ? " bg-dashboard-active/60" : "")}>
                <th scope="row" className="px-[13px] py-[10px] font-normal">
                  <button type="button" className={textLink} onClick={() => onOpen(row)}>
                    {product.name}{sku && <span className="font-normal"> · {sku.skuId}</span>}
                  </button>
                </th>
                <td className="px-[13px] py-[10px] break-words">{sku ? sku.color + " · " + sku.size : "SKU 미등록"}</td>
                <td className="px-[13px] py-[10px] whitespace-nowrap">{sku ? formatWon(sku.purchaseCost) : "—"}</td>
                <td className={"px-[13px] py-[10px] whitespace-nowrap" + (prices ? " font-bold text-brand" : "")}>
                  {sku ? formatWon(sku.basePrice) : "—"}
                </td>
                <td className="px-[13px] py-[10px]">{product.active && (sku?.active ?? true) ? "활성" : "비활성"}</td>
              </tr>
            );
          })}
          {!rows.length && (
            <tr><td colSpan={5} className="px-[13px] py-5 text-muted">{prices ? "이 페이지에 가격을 표시할 SKU가 없습니다." : "조건에 맞는 등록 상품이 없습니다."}</td></tr>
          )}
        </tbody>
      </table>
    </div>
  );
}
