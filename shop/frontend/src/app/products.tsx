"use client";

import { useEffect, useState, type FormEvent } from "react";
import { explain, shop, won, type Page, type Product } from "./shop-api";

export function Products({ selected, onSelect, onAdd }: {
  selected: string | null; onSelect: (productId: string | null) => void; onAdd: (sku: string, quantity: number) => Promise<boolean>;
}) {
  const [term, setTerm] = useState("");
  const [search, setSearch] = useState({ q: "", page: 0 });
  const [reload, setReload] = useState(0);
  const [list, setList] = useState<Page<Product>>();
  const [product, setProduct] = useState<Product>();
  const [sku, setSku] = useState("");
  const [quantity, setQuantity] = useState(1);
  const [error, setError] = useState("");
  const [adding, setAdding] = useState(false);

  useEffect(() => {
    const controller = new AbortController();

    async function load() {
      setError("");
      setList(undefined);
      setProduct(undefined);
      try {
        if (selected) {
          const result = await shop<Product>("products/" + selected, { signal: controller.signal });
          if (controller.signal.aborted) return;
          setProduct(result);
          setSku(result.skus[0]?.skuId ?? "");
          setQuantity(1);
        } else {
          const query = new URLSearchParams({ page: String(search.page), size: "12" });
          if (search.q) query.set("q", search.q);
          const result = await shop<Page<Product>>("products?" + query, { signal: controller.signal });
          if (!controller.signal.aborted) setList(result);
        }
      } catch (failure) {
        if (!controller.signal.aborted) setError(explain(failure));
      }
    }
    void load();
    return () => controller.abort();
  }, [selected, search, reload]);

  const variant = product?.productId === selected ? product?.skus.find((item) => item.skuId === sku) : undefined;
  async function add(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!variant || adding) return;
    setAdding(true);
    try { await onAdd(variant.skuId, quantity); }
    finally { setAdding(false); }
  }

  return (
    <>
      {selected ? (
        <>
          <button className="shop-link mb-4 text-sm" onClick={() => onSelect(null)}>상품 목록으로</button>
          {product && product.productId === selected && (
            <div className="grid items-start gap-4 sm:grid-cols-[3fr_2fr]">
              <section className="shop-panel">
                <h1 className="text-2xl font-bold">{product.name}</h1>
                <p className="mt-2 text-sm text-muted">옵션 {product.skus.length}종</p>
              </section>
              <form className="shop-panel grid gap-4" onSubmit={add}>
                <h2 className="font-bold">상품 옵션</h2>
                <label className="grid gap-1 text-sm text-muted">색상 / 사이즈
                  <select className="shop-input" value={sku} onChange={(event) => setSku(event.target.value)}>
                    {product.skus.map((item) => <option key={item.skuId} value={item.skuId}>{item.color} / {item.size} · {item.skuId}</option>)}
                  </select>
                </label>
                <label className="grid gap-1 text-sm text-muted">수량
                  <input className="shop-input" type="number" min={1} max={2147483647} value={quantity}
                    onChange={(event) => setQuantity(event.target.valueAsNumber || 1)} required />
                </label>
                {variant && <p className="text-right font-bold">{won.format(BigInt(variant.basePrice) * BigInt(Math.trunc(quantity)))}</p>}
                <button className="shop-button" disabled={adding || !variant}>장바구니에 담기</button>
              </form>
            </div>
          )}
        </>
      ) : (
        <>
          <h1 className="text-[26px] font-bold">상품</h1>
          <p className="mt-1 text-sm text-muted">판매 중인 상품을 검색하고 색상과 사이즈를 확인합니다.</p>
          <form className="my-4 flex gap-2" onSubmit={(event) => { event.preventDefault(); setSearch({ q: term.trim(), page: 0 }); }}>
            <input className="shop-input w-full max-w-sm" type="search" aria-label="상품 검색" placeholder="상품명 또는 SKU"
              value={term} maxLength={100} onChange={(event) => setTerm(event.target.value)} />
            <button className="shop-button">검색</button>
          </form>
          {list && (
            <>
              {list.items.length === 0 && <p className="shop-panel text-sm text-muted">조회된 상품이 없습니다.</p>}
              <ul className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
                {list.items.map((item) => (
                  <li className="shop-panel" key={item.productId}>
                    <h2 className="font-bold">{item.name}</h2>
                    <p className="my-2 text-sm text-muted">{item.skus.length}개 옵션</p>
                    {item.skus.length > 0 && <p className="mb-3 font-semibold">
                      {won.format(item.skus.map(({ basePrice }) => BigInt(basePrice)).reduce((min, price) => price < min ? price : min))}
                      {item.skus.length > 1 ? "부터" : ""}
                    </p>}
                    <button className="shop-link text-sm" onClick={() => onSelect(item.productId)}>{item.name} 상세</button>
                  </li>
                ))}
              </ul>
              {(list.hasNext || list.page > 0) && <nav className="mt-4 flex items-center gap-4 text-sm" aria-label="상품 페이지">
                <button className="shop-button" disabled={!list.page} onClick={() => setSearch({ ...search, page: list.page - 1 })}>이전</button>
                <span>{list.page + 1}페이지</span>
                <button className="shop-button" disabled={!list.hasNext} onClick={() => setSearch({ ...search, page: list.page + 1 })}>다음</button>
              </nav>}
            </>
          )}
        </>
      )}
      {error ? (
        <div role="alert" className="shop-panel mt-4 text-sm">{error} <button className="shop-link ml-2" onClick={() => setReload(reload + 1)}>다시 조회</button></div>
      ) : (selected ? !product : !list) && <p className="mt-4 text-sm text-muted" role="status">상품을 불러오는 중입니다.</p>}
    </>
  );
}
