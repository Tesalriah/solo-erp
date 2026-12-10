"use client";

import { useEffect, useState } from "react";

import { listProducts, listReferences, type Filters, type Page, type Product } from "./api";
import { CatalogNotice, CatalogPagination, field, outlineButton, primaryButton, selectedButton } from "./controls";
import { CatalogEditor, type EditorView, type References } from "./editor";
import { ProductTable, rowKey, type ProductRow } from "./product-table";
import { Suppliers } from "./suppliers";

const emptyFilters: Filters = { q: "", categoryId: "", seasonId: "", active: "" };
const emptyReferences: References = { categories: [], seasons: [] };

type LoadResult<T> = { key: string; data: T } | { key: string; error: unknown };

function loadError(result: LoadResult<unknown> | null, key: string) {
  return result?.key === key && "error" in result ? result : null;
}

export function CatalogWorkspace() {
  const [tab, setTab] = useState<"products" | "prices" | "suppliers">("products");
  const [draft, setDraft] = useState(emptyFilters);
  const [filters, setFilters] = useState(emptyFilters);
  const [page, setPage] = useState(0);
  const [version, setVersion] = useState(0);
  const [refVersion, setRefVersion] = useState(0);
  const [supplierVersion, setSupplierVersion] = useState(0);
  const showSuppliers = tab === "suppliers";
  const [productResult, setProductResult] = useState<LoadResult<Page<Product>> | null>(null);
  const [refResult, setRefResult] = useState<LoadResult<References> | null>(null);
  const [editor, setEditor] = useState<EditorView | null>(null);
  const [selected, setSelected] = useState<string>();
  const [notice, setNotice] = useState("");

  const productKey = JSON.stringify([filters, page, version]);
  const referenceKey = String(refVersion);

  useEffect(() => {
    const controller = new AbortController();
    listProducts(filters, page, controller.signal).then((data) => {
      if (!controller.signal.aborted) setProductResult({ key: productKey, data });
    }).catch((error: unknown) => {
      if (!controller.signal.aborted) setProductResult({ key: productKey, error });
    });
    return () => controller.abort();
  }, [filters, page, productKey]);

  useEffect(() => {
    const controller = new AbortController();
    Promise.all([listReferences("categories", controller.signal), listReferences("seasons", controller.signal)])
      .then(([categories, seasons]) => {
        if (!controller.signal.aborted) setRefResult({ key: referenceKey, data: { categories, seasons } });
      }).catch((error: unknown) => {
        if (!controller.signal.aborted) setRefResult({ key: referenceKey, error });
      });
    return () => controller.abort();
  }, [referenceKey]);

  const products = productResult?.key === productKey && "data" in productResult ? productResult.data : null;
  const references = refResult && "data" in refResult ? refResult.data : emptyReferences;
  const referenceReady = refsAvailable(refResult);
  const productFailure = loadError(productResult, productKey);
  const referenceFailure = loadError(refResult, referenceKey);
  const blocked = productFailure?.error && !products;

  // 상품 단위 페이지 안에서 SKU를 펼쳐 보여 준다. 상품만 등록된 경우에도 상세에 접근할 수 있다.
  const rows = products?.items.flatMap<ProductRow>((product) => product.skus.length
    ? product.skus.map((sku) => ({ product, sku }))
    : tab === "products" ? [{ product }] : []) ?? [];
  const selectedRow = rows.find((row) => rowKey(row) === selected) ?? rows[0];

  function openProduct(row: ProductRow, editSku = false) {
    setSelected(rowKey(row));
    setNotice("");
    setEditor({ kind: "read-product", id: row.product.productId, skuId: editSku ? row.sku?.skuId : undefined });
  }

  function refreshProducts() {
    setVersion((current) => current + 1);
  }

  function refreshReferences() {
    setRefVersion((current) => current + 1);
  }

  function clearFilters() {
    setDraft(emptyFilters);
    setFilters(emptyFilters);
    setPage(0);
    setSelected(undefined);
  }

  function changeTab(next: typeof tab) {
    setNotice("");
    setTab(next);
  }

  return (
    <main className="min-w-0 px-4 pt-[27px] pb-10 sm:px-[25px]">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-[26px] leading-[33.8px] font-bold tracking-[-0.045em]">상품 · SKU · 가격 · 거래처</h1>
          <p className="mt-1 text-xs leading-[18.6px] text-muted">기준정보 관리</p>
        </div>
        <button type="button" className={primaryButton} disabled={!!blocked || (!showSuppliers && !referenceReady)}
          onClick={() => {
            setNotice("");
            setEditor(showSuppliers ? { kind: "reference-form", resource: "suppliers" } : { kind: "product-form" });
          }}>{showSuppliers ? "거래처 등록" : "상품 등록"}</button>
      </div>

      {notice && <p role="status" className="mt-3 text-sm font-bold text-dashboard-active-text">{notice}</p>}

      <div className="mt-[17px] flex flex-wrap items-center justify-between gap-2">
        <div role="group" aria-label="상품 관리 보기" className="flex flex-wrap gap-[7px]">
          <button type="button" className={tabClass(tab === "products")} aria-pressed={tab === "products"}
            onClick={() => changeTab("products")}>상품 · SKU</button>
          <button type="button" className={tabClass(tab === "prices")} aria-pressed={tab === "prices"}
            onClick={() => changeTab("prices")}>기준가격</button>
          <button type="button" className={tabClass(showSuppliers)} aria-pressed={showSuppliers}
            onClick={() => changeTab("suppliers")}>거래처</button>
        </div>
        {!showSuppliers && <div className="flex flex-wrap gap-[7px]">
          <button type="button" className={outlineButton} disabled={!!blocked || !referenceReady}
            onClick={() => { setNotice(""); setEditor({ kind: "references", resource: "categories" }); }}>카테고리 관리</button>
          <button type="button" className={outlineButton} disabled={!!blocked || !referenceReady}
            onClick={() => { setNotice(""); setEditor({ kind: "references", resource: "seasons" }); }}>시즌 관리</button>
        </div>}
      </div>

      {showSuppliers ? <Suppliers version={supplierVersion} onOpen={(id) => {
        setNotice("");
        setEditor({ kind: "read-reference", resource: "suppliers", id });
      }} /> : (
        <>
          <form className="mt-[14px] flex flex-wrap items-center gap-[7px]" role="search" aria-label="등록 상품 검색"
            onSubmit={(event) => {
              event.preventDefault();
              setFilters({ ...draft, q: draft.q.trim() });
              setPage(0);
              setSelected(undefined);
              setNotice("");
            }}>
            <input type="search" className={field + " sm:w-[154px]"} aria-label="상품명·SKU·바코드"
              placeholder="상품명·SKU·바코드" maxLength={100} value={draft.q}
              onChange={(event) => setDraft({ ...draft, q: event.target.value })} />
            <select className={field + " w-auto max-w-full sm:w-[125px]"} aria-label="카테고리 필터" value={draft.categoryId}
              onChange={(event) => setDraft({ ...draft, categoryId: event.target.value })}>
              <option value="">카테고리 전체</option>
              {references.categories.map((item) => <option value={item.id} key={item.id}>{item.name}</option>)}
            </select>
            <select className={field + " w-auto max-w-full sm:w-[112px]"} aria-label="시즌 필터" value={draft.seasonId}
              onChange={(event) => setDraft({ ...draft, seasonId: event.target.value })}>
              <option value="">시즌 전체</option>
              {references.seasons.map((item) => <option value={item.id} key={item.id}>{item.name}</option>)}
            </select>
            <select className={field + " w-auto max-w-full sm:w-[107px]"} aria-label="상품 활성 상태" value={draft.active}
              onChange={(event) => setDraft({ ...draft, active: event.target.value })}>
              <option value="">상태 전체</option>
              <option value="true">활성</option>
              <option value="false">비활성</option>
            </select>
            <button type="submit" className={outlineButton}>검색</button>
            <button type="button" className={outlineButton} onClick={clearFilters}>초기화</button>
          </form>

          {referenceFailure && !productFailure && <div className="mt-[14px]">
            <CatalogNotice error={referenceFailure.error} retry={refreshReferences} />
          </div>}

          <section aria-labelledby="catalog-products-title" className="mt-[14px] min-w-0 overflow-hidden rounded-[9px] border border-outline bg-white">
            <h2 id="catalog-products-title" className="px-[14px] py-[13px] text-sm leading-[18.2px] font-bold">
              {tab === "products" ? "등록 상품" : "SKU 기준가격"}
            </h2>
            {productFailure ? <div className="p-3 pt-0"><CatalogNotice error={productFailure.error} retry={refreshProducts} /></div>
              : products ? <ProductTable rows={rows} prices={tab === "prices"} selected={selected}
                onOpen={(row) => openProduct(row, tab === "prices")} />
                : <p role="status" className="border-t border-outline px-[13px] py-5 text-xs text-muted">상품을 불러오는 중…</p>}
          </section>

          <div className="mt-3 flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap gap-[7px]">
              <button type="button" className={outlineButton} disabled={!selectedRow}
                onClick={() => selectedRow && openProduct(selectedRow)}>상품 상세</button>
              <button type="button" className={primaryButton} disabled={!selectedRow?.sku}
                onClick={() => selectedRow && openProduct(selectedRow, true)}>SKU 수정</button>
            </div>
            {products && <CatalogPagination label="등록 상품 페이지" page={products.page} hasNext={products.hasNext} onPage={setPage} />}
          </div>
        </>
      )}

      <CatalogEditor view={editor} references={references} onChange={setEditor} onSaved={(kind) => {
        if (kind === "products") refreshProducts();
        else if (kind === "suppliers") setSupplierVersion((current) => current + 1);
        else refreshReferences();
        setNotice("변경사항을 저장했습니다.");
      }} />
    </main>
  );
}

function refsAvailable(result: LoadResult<References> | null) {
  return result !== null && "data" in result;
}

function tabClass(active: boolean) {
  return active ? selectedButton : outlineButton;
}
