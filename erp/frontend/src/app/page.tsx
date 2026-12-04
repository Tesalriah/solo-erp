import { redirect } from "next/navigation";

import { CONNECTION_ERROR } from "../auth/client";
import { LogoutButton } from "../auth/logout-button";
import { loadStaffSession } from "../auth/server";

const areas = [
  { title: "기준정보", description: "상품·SKU, 거래처, 장소" },
  { title: "재고", description: "재고·예약·이력" },
  { title: "구매·물류", description: "발주·입고·출고·이동" },
];

export default async function Home() {
  const session = await loadStaffSession();
  if (session.kind === "signed-out") redirect("/login");

  if (session.kind === "unavailable") {
    return (
      <main className="mx-auto w-full max-w-[1040px] px-6 py-8">
        <h1 className="text-[26px] font-bold">세션 확인 실패</h1>
        <p role="alert" className="mt-2 text-sm text-muted">{CONNECTION_ERROR}</p>
        <a href="/" className="mt-4 inline-block text-sm font-bold text-brand underline underline-offset-4">다시 확인</a>
      </main>
    );
  }

  const { staff } = session;

  return (
    <main className="mx-auto w-full max-w-[1040px] px-6 py-7 sm:py-9">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-[26px] leading-[1.3] font-bold">ERP 운영</h1>
          <p className="mt-1 text-sm text-muted">{staff.displayName} 님</p>
        </div>
        <LogoutButton />
      </div>
      <dl className="mt-6 grid gap-4 rounded-[9px] border border-outline bg-white p-5 text-sm sm:grid-cols-2">
        <div>
          <dt className="text-xs font-bold text-muted">역할</dt>
          <dd className="mt-1 break-words">{staff.roles.join(", ") || "배정된 역할 없음"}</dd>
        </div>
        <div>
          <dt className="text-xs font-bold text-muted">소속 장소</dt>
          <dd className="mt-1 break-words">{staff.locationIds.join(", ") || "배정된 장소 없음"}</dd>
        </div>
      </dl>
      <section aria-labelledby="erp-areas" className="mt-7">
        <h2 id="erp-areas" className="mb-3 text-lg font-bold">업무 범위</h2>
        <ul className="grid grid-cols-[repeat(auto-fit,minmax(min(100%,12rem),1fr))] gap-3.5">
          {areas.map(({ title, description }) => (
            <li key={title} className="rounded-[9px] border border-outline bg-white p-4">
              <h3 className="font-bold">{title}</h3>
              <p className="mt-1 text-sm text-muted">{description}</p>
            </li>
          ))}
        </ul>
      </section>
    </main>
  );
}
