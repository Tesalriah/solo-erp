import Link from "next/link";

const menu = [
  "운영 현황", "상품 · 거래처", "직원 · 권한", "재고 · 예약", "실사", "발주 · 입고",
  "출고", "재고 이동", "반품", "통계", "연동 · 감사", "모니터링",
];

export const erpWorkspaceLayout = "grid min-h-0 flex-1 grid-rows-[auto_1fr] md:grid-cols-[148px_minmax(0,1fr)] md:grid-rows-[1fr]";

const itemClass = "block w-full rounded-md px-[9px] py-[7px] text-left outline-brand hover:bg-dashboard-active";

export function ErpNavigation({ current, onStatistics }: { current: "home" | "catalog" | "organization" | "inventory" | "shipments" | "purchase-orders"; onStatistics?: () => void }) {
  return (
    <nav aria-label="ERP 업무 메뉴" className="min-w-0 border-b border-outline bg-white md:border-r md:border-b-0">
      <ul className="flex gap-0.5 overflow-x-auto px-[9px] py-2 text-xs leading-[18.6px] text-dashboard-menu md:flex-col md:overflow-visible md:py-[17px]">
        {menu.map((entry, index) => {
          const page = index === 0 ? "home" : index === 1 ? "catalog" : index === 2 ? "organization" : index === 3 ? "inventory" : index === 5 ? "purchase-orders" : index === 6 ? "shipments" : null;
          const active = page === current;
          return (
            <li key={entry} className="shrink-0 whitespace-nowrap md:shrink">
              {page ? (
                <Link href={page === "home" ? "/" : "/" + page} aria-current={active ? "page" : undefined}
                  className={itemClass + (active ? " bg-dashboard-active font-extrabold text-dashboard-active-text" : "")}>
                  {entry}
                </Link>
              ) : entry === "통계" && onStatistics ? (
                <button type="button" onClick={onStatistics} className={itemClass}>{entry}</button>
              ) : (
                <span aria-disabled="true" title="업무 화면 연결 준비 중" className="block px-[9px] py-[7px]">
                  {entry}
                </span>
              )}
            </li>
          );
        })}
      </ul>
    </nav>
  );
}
