"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";

import { type Page } from "../catalog/api";
import { CatalogNotice, CatalogPagination, Field, field, outlineButton, primaryButton, selectedButton, textLink } from "../catalog/controls";
import { createLocation, getLocation, listLocations, locationTypes, updateLocation, type Location, type LocationType } from "./api";

type View =
  | { kind: "loading"; id: string }
  | { kind: "detail"; location: Location }
  | { kind: "form"; location?: Location };

const permission = "장소를 관리하려면 본사 관리자 권한이 필요합니다.";
const duplicate = "이미 등록된 장소 코드입니다.";

export function LocationWorkspace() {
  const [query, setQuery] = useState({ text: "", page: 0, revision: 0 });
  const [result, setResult] = useState<{ query: typeof query; data?: Page<Location>; error?: { cause: unknown } }>();
  const [draft, setDraft] = useState("");
  const [view, setView] = useState<View | null>(null);
  const [notice, setNotice] = useState("");
  const [failure, setFailure] = useState<{ cause: unknown }>();
  const [pending, setPending] = useState(false);
  const dialog = useRef<HTMLDialogElement>(null);
  const saving = useRef(false);
  const open = view !== null;

  useEffect(() => {
    const aborter = new AbortController();
    listLocations(query.text, query.page, aborter.signal).then((data) => {
      if (!aborter.signal.aborted) setResult({ query, data });
    }).catch((cause) => {
      if (!aborter.signal.aborted) setResult({ query, error: { cause } });
    });
    return () => aborter.abort();
  }, [query]);

  useEffect(() => {
    if (open) dialog.current?.showModal();
    else dialog.current?.close();
  }, [open]);

  useEffect(() => {
    if (view?.kind !== "loading") return;
    const aborter = new AbortController();
    getLocation(view.id, aborter.signal).then((location) => {
      if (!aborter.signal.aborted) setView({ kind: "detail", location });
    }).catch((cause) => {
      if (!aborter.signal.aborted) setFailure({ cause });
    });
    return () => aborter.abort();
  }, [view]);

  const current = result?.query === query ? result : undefined;
  const detail = view?.kind === "detail" ? view.location : undefined;
  const editing = view?.kind === "form" ? view.location : undefined;

  function change(next: View | null) {
    if (saving.current) return;
    setFailure(undefined);
    setView(next);
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (saving.current) return;
    saving.current = true;
    setPending(true);
    setFailure(undefined);
    const form = new FormData(event.currentTarget);
    const name = String(form.get("name")).trim();
    const active = form.get("active") === "true";
    try {
      // 수정한 값만 보내 다른 관리자의 변경을 덮어쓰지 않는다.
      const location = editing ? await updateLocation(editing.id, {
        ...(name !== editing.name ? { name } : {}),
        ...(active !== editing.active ? { active } : {}),
      }) : await createLocation({
        name, code: String(form.get("code")).trim(), type: form.get("type") as LocationType,
      });
      setView({ kind: "detail", location });
      setNotice("변경사항을 저장했습니다.");
      setQuery((q) => ({ ...q, revision: q.revision + 1 }));
    } catch (cause) {
      setFailure({ cause });
    } finally {
      saving.current = false;
      setPending(false);
    }
  }

  return (
    <main className="min-w-0 px-4 pt-[27px] pb-10 sm:px-[25px]">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-[26px] leading-[33.8px] font-bold tracking-[-0.045em]">조직 · 장소 · 권한</h1>
          <p className="mt-1 text-xs text-muted">조직과 계정 관리</p>
        </div>
        <button type="button" className={primaryButton} disabled={!current?.data}
          onClick={() => { setNotice(""); change({ kind: "form" }); }}>장소 등록</button>
      </div>
      <div role="group" aria-label="조직 관리 보기" className="mt-[17px] flex flex-wrap gap-[7px]">
        <button type="button" className={outlineButton} disabled title="사원 화면 준비 중">사원</button>
        <button type="button" className={selectedButton} aria-pressed="true">부서 · 장소</button>
        <button type="button" className={outlineButton} disabled title="역할 화면 준비 중">역할 · 권한</button>
      </div>
      {notice && <p role="status" className="mt-3 text-sm font-bold text-dashboard-active-text">{notice}</p>}
      <form className="mt-[14px] flex flex-wrap items-center gap-[7px]" role="search" aria-label="장소 검색"
        onSubmit={(event) => { event.preventDefault(); setQuery((q) => ({ ...q, text: draft.trim(), page: 0 })); }}>
        <input type="search" className={field + " sm:w-[185px]"} aria-label="장소 이름·코드" placeholder="장소 이름·코드"
          maxLength={100} value={draft} onChange={(event) => setDraft(event.target.value)} />
        <button type="submit" className={outlineButton}>검색</button>
        <button type="button" className={outlineButton} onClick={() => { setDraft(""); setQuery((q) => ({ ...q, text: "", page: 0 })); }}>초기화</button>
      </form>
      <section aria-labelledby="registered-locations" className="mt-[14px] min-w-0 overflow-hidden rounded-[9px] border border-outline bg-white">
        <h2 id="registered-locations" className="px-[14px] py-[13px] text-sm font-bold">등록 장소</h2>
        {!current ? <p role="status" className="border-t border-outline px-3 py-5 text-xs text-muted">장소를 불러오는 중…</p>
          : current.error ? <div className="p-3 pt-0"><CatalogNotice error={current.error.cause} permission={permission}
            retry={() => setQuery((q) => ({ ...q, revision: q.revision + 1 }))} /></div>
            : <table className="w-full table-fixed text-left text-xs leading-[17.4px]">
              <colgroup><col className="w-[37%]" /><col className="w-[24%]" /><col className="w-[22%]" /><col className="w-[17%]" /></colgroup>
              <thead className="border-y border-dashboard-row bg-dashboard-table text-dashboard-menu">
                <tr>{["장소 이름", "장소 코드", "유형", "상태"].map((column) => (
                  <th key={column} scope="col" className="px-2 py-[10px] sm:px-[13px]">{column}</th>
                ))}</tr>
              </thead>
              <tbody>
                {current.data?.items.map((location) => <tr key={location.id} className="border-b border-dashboard-row last:border-0">
                  <th scope="row" className="px-2 py-[10px] sm:px-[13px]">
                    <button className={textLink} type="button" onClick={() => change({ kind: "loading", id: location.id })}>{location.name}</button>
                  </th>
                  <td className="break-all px-2 py-[10px] sm:px-[13px]">{location.code}</td>
                  <td className="px-2 py-[10px] sm:px-[13px]">{locationTypes[location.type]}</td>
                  <td className="px-2 py-[10px] sm:px-[13px]">{location.active ? "활성" : "비활성"}</td>
                </tr>)}
                {!current.data?.items.length && <tr><td colSpan={4} className="px-3 py-5 text-muted">조회된 장소가 없습니다.</td></tr>}
              </tbody>
            </table>}
      </section>
      {current?.data && <div className="mt-3 flex justify-end"><CatalogPagination label="등록 장소 페이지"
        page={current.data.page} hasNext={current.data.hasNext} onPage={(page) => setQuery((q) => ({ ...q, page }))} /></div>}

      <dialog ref={dialog} aria-labelledby="location-dialog-title" onCancel={(event) => { event.preventDefault(); change(null); }}
        className="fixed inset-0 m-auto max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-xl overflow-y-auto rounded-[10px] border border-outline bg-white p-5 text-ink shadow-lg backdrop:bg-ink/35">
        <header className="mb-4 flex items-center justify-between gap-2">
          <h2 id="location-dialog-title" className="text-lg font-bold">
            {view?.kind === "form" ? editing ? "장소 수정" : "장소 등록" : "장소 상세"}
          </h2>
          <button type="button" disabled={pending} className={outlineButton} onClick={() => change(null)}>닫기</button>
        </header>
        {failure && <div className="mb-4"><CatalogNotice error={failure.cause} duplicate={duplicate} permission={permission} /></div>}
        {view?.kind === "loading" && !failure && <p role="status" className="text-sm text-muted">장소를 불러오는 중…</p>}
        {detail && <>
          <dl className="grid gap-3 rounded-[7px] border border-outline p-3 text-sm sm:grid-cols-2">
            {[[ "장소 이름", detail.name ], [ "장소 코드", detail.code ], [ "유형", locationTypes[detail.type] ], [ "상태", detail.active ? "활성" : "비활성" ]].map(([key, value]) => (
              <div key={key}><dt className="text-xs text-muted">{key}</dt><dd className="break-words">{value}</dd></div>
            ))}
          </dl>
          <div className="mt-4 flex justify-end"><button type="button" className={primaryButton}
            onClick={() => change({ kind: "form", location: detail })}>장소 수정</button></div>
        </>}
        {view?.kind === "form" && <form className="grid gap-4" onSubmit={(event) => void save(event)}>
          <Field label="장소 코드"><input name="code" className={field} required maxLength={64}
            pattern={"[A-Za-z0-9_\\-]+"} readOnly={!!editing} defaultValue={editing?.code} /></Field>
          <Field label="장소 이름"><input name="name" className={field} required maxLength={160} pattern=".*\S.*" defaultValue={editing?.name} /></Field>
          <Field label="장소 유형">{editing ? <input className={field} readOnly value={locationTypes[editing.type]} />
            : <select name="type" className={field} required defaultValue="">
              <option value="">유형 선택</option>
              {Object.entries(locationTypes).map(([code, label]) => <option key={code} value={code}>{label}</option>)}
            </select>}</Field>
          {editing && <Field label="상태"><select name="active" className={field} defaultValue={String(editing.active)}>
            <option value="true">활성</option><option value="false">비활성</option>
          </select></Field>}
          <div className="flex flex-wrap justify-end gap-2">
            <button type="button" className={outlineButton} disabled={pending}
              onClick={() => change(editing ? { kind: "detail", location: editing } : null)}>취소</button>
            <button type="submit" className={primaryButton} disabled={pending}>{pending ? "저장 중…" : "저장"}</button>
          </div>
        </form>}
      </dialog>
    </main>
  );
}
