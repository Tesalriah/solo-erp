"use client";

import { useRef, useState } from "react";

const menu = [
  "운영 현황", "상품 · 거래처", "직원 · 권한", "재고 · 예약", "실사", "발주 · 입고",
  "출고", "재고 이동", "반품", "통계", "연동 · 감사", "모니터링",
];

// 실시간 통계 API가 연결되기 전까지 Figma ERP-01의 예시 값을 사용한다.
const metrics = [
  { name: "순매출", value: "₩3,480,000", detail: "오늘 · 서울 영업일" },
  { name: "가용재고", value: "1,284", detail: "전체 장소" },
  { name: "승인 대기", value: "4건", detail: "발주 2 · 실사 2" },
  { name: "연동 확인 필요", value: "2건", detail: "최근 24시간" },
];

const workItems = [
  { name: "실사 수량 차이", target: "SKU-TS-BLK-M", location: "중앙 물류센터", status: "예약 보류" },
  { name: "발주 승인", target: "PO-1042", location: "중앙 물류센터", status: "대기" },
  { name: "판매 전송", target: "POS-321", location: "강남점", status: "확인 필요" },
];

type WorkItem = (typeof workItems)[number];
type Detail = { kind: "statistics" } | { kind: "work"; item: WorkItem };

const control = "flex min-h-[34px] items-center gap-1 rounded-[7px] border border-dashboard-frame bg-white px-3 text-xs text-dashboard-control";
const select = "min-w-0 flex-1 cursor-pointer appearance-none bg-transparent py-1 outline-brand";

export function Dashboard() {
  const [period, setPeriod] = useState("오늘");
  const [location, setLocation] = useState("전체");
  const [detail, setDetail] = useState<Detail>({ kind: "statistics" });
  const dialog = useRef<HTMLDialogElement>(null);
  const hasSummary = period === "오늘" && location === "전체";
  const visibleItems = period === "오늘"
    ? workItems.filter((item) => location === "전체" || item.location === location)
    : [];

  function showDetail(next: Detail) {
    setDetail(next);
    dialog.current?.showModal();
  }

  return (
    <div className="grid min-h-0 flex-1 grid-rows-[auto_1fr] md:grid-cols-[148px_minmax(0,1fr)] md:grid-rows-[1fr]">
      <nav aria-label="ERP 업무 메뉴" className="min-w-0 border-b border-outline bg-white md:border-r md:border-b-0">
        <ul className="flex gap-0.5 overflow-x-auto px-[9px] py-2 text-xs leading-[18.6px] text-dashboard-menu md:flex-col md:overflow-visible md:py-[17px]">
          {menu.map((entry, index) => (
            <li key={entry} className="shrink-0 whitespace-nowrap md:shrink">
              {index === 0 ? (
                <a href="/" aria-current="page" className="block rounded-md bg-dashboard-active px-[9px] py-[7px] font-extrabold text-dashboard-active-text outline-brand">
                  {entry}
                </a>
              ) : entry === "통계" ? (
                <button type="button" onClick={() => showDetail({ kind: "statistics" })} className="w-full rounded-md px-[9px] py-[7px] text-left outline-brand hover:bg-dashboard-active">
                  {entry}
                </button>
              ) : (
                <span aria-disabled="true" title="업무 화면 연결 준비 중" className="block px-[9px] py-[7px]">
                  {entry}
                </span>
              )}
            </li>
          ))}
        </ul>
      </nav>

      <main className="min-w-0 px-4 pt-[27px] pb-10 sm:px-[25px]">
        <div className="flex items-center justify-between gap-3">
          <div>
            <h1 className="text-[26px] leading-[33.8px] font-bold tracking-[-0.045em]">대시보드</h1>
            <p className="mt-1 text-xs leading-[18.6px] text-muted">전사 운영 현황</p>
          </div>
          <button type="button" onClick={() => showDetail({ kind: "statistics" })} className="min-h-[34px] shrink-0 rounded-[7px] border border-brand bg-brand px-3 py-1.5 text-xs font-bold text-white outline-offset-2 outline-brand hover:bg-brand-hover">
            상세 통계
          </button>
        </div>

        <div className="mt-[19px] flex flex-wrap items-center gap-[7px]" aria-label="대시보드 필터">
          <label className={control + " w-[155px]"}>
            기간
            <select aria-label="기간" className={select} value={period} onChange={(event) => setPeriod(event.target.value)}>
              <option>오늘</option>
              <option>이번 달</option>
            </select>
          </label>
          <label className={control + (location === "중앙 물류센터" ? " w-[132px]" : " w-[105px]")}>
            장소
            <select aria-label="장소" className={select} value={location} onChange={(event) => setLocation(event.target.value)}>
              <option>전체</option>
              <option>중앙 물류센터</option>
              <option>강남점</option>
            </select>
          </label>
          <span className="ml-auto text-[11px] text-muted">예시 데이터</span>
        </div>

        <dl className="mt-[15px] grid grid-cols-2 gap-[10px] lg:grid-cols-4">
          {metrics.map((metric) => (
            <div key={metric.name} className="min-h-[107px] rounded-[9px] border border-outline bg-white px-[13px] py-[14px]">
              <dt className="text-xs leading-[18.6px] font-bold text-muted">{metric.name}</dt>
              <dd className="py-[3px] text-xl leading-[31px] font-extrabold">{hasSummary ? metric.value : "—"}</dd>
              <dd className="text-[11px] leading-[17.05px] text-muted">{hasSummary ? metric.detail : "예시 집계 없음"}</dd>
            </div>
          ))}
        </dl>

        <section aria-labelledby="priority-work" className="mt-[15px] overflow-hidden rounded-[9px] border border-outline bg-white">
          <h2 id="priority-work" className="border-b border-outline px-[14px] py-[13px] text-sm leading-[18.2px] font-bold">
            우선 확인할 업무
          </h2>
          <div className="overflow-x-auto">
            <table className="w-full min-w-[440px] text-left text-xs leading-[17.4px]">
              <colgroup>
                <col className="w-[26.4%]" /><col className="w-[26.4%]" /><col className="w-[25.3%]" /><col />
              </colgroup>
              <thead className="bg-dashboard-table text-dashboard-menu">
                <tr>
                  {["업무", "대상", "장소", "상태"].map((name) => (
                    <th key={name} scope="col" className="border-b border-dashboard-row px-[13px] py-[10px] font-bold">{name}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {visibleItems.map((item) => (
                  <tr key={item.target} className="border-b border-dashboard-row last:border-0">
                    <th scope="row" className="px-[13px] py-[10px]">
                      <button type="button" onClick={() => showDetail({ kind: "work", item })} className="text-left font-bold text-brand underline underline-offset-2 outline-brand">
                        {item.name}
                      </button>
                    </th>
                    <td className="px-[13px] py-[10px]">{item.target}</td>
                    <td className="px-[13px] py-[10px]">{item.location}</td>
                    <td className="px-[13px] py-[10px]">
                      <span className="inline-block rounded bg-dashboard-warning-soft px-[5px] py-0.5 whitespace-nowrap text-dashboard-warning">
                        {item.status}
                      </span>
                    </td>
                  </tr>
                ))}
                {visibleItems.length === 0 && <tr><td colSpan={4} className="px-[13px] py-5 text-muted">선택한 조건의 예시 업무가 없습니다.</td></tr>}
              </tbody>
            </table>
          </div>
        </section>
      </main>

      <dialog
        ref={dialog}
        aria-labelledby="dashboard-detail-title"
        className="fixed inset-0 m-auto w-[calc(100%-2rem)] max-w-sm rounded-[9px] border border-outline bg-white p-5 text-ink backdrop:bg-ink/30"
      >
        <h2 id="dashboard-detail-title" className="mb-3 text-lg font-bold">
          {detail.kind === "statistics" ? "상세 통계" : detail.item.name}
        </h2>
        <p className="mb-2 text-xs text-muted">예시 데이터</p>
        {detail.kind === "statistics" ? (
          <dl className="grid grid-cols-2 gap-3 text-sm">
            {metrics.map((metric) => (
              <div key={metric.name}><dt className="text-muted">{metric.name}</dt><dd className="font-bold">{hasSummary ? metric.value : "—"}</dd></div>
            ))}
          </dl>
        ) : (
          <dl className="grid grid-cols-[auto_1fr] gap-2 text-sm">
            <dt className="text-muted">대상</dt><dd>{detail.item.target}</dd>
            <dt className="text-muted">장소</dt><dd>{detail.item.location}</dd>
            <dt className="text-muted">상태</dt><dd>{detail.item.status}</dd>
          </dl>
        )}
        <form method="dialog" className="mt-4 flex justify-end">
          <button type="submit" className="rounded-md border border-outline px-3 py-1.5 text-sm font-bold text-brand outline-brand">닫기</button>
        </form>
      </dialog>
    </div>
  );
}
