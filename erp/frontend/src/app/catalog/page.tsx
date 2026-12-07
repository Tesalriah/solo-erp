import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";

import { CONNECTION_ERROR } from "../../auth/client";
import { loadStaffSession } from "../../auth/server";
import { CatalogWorkspace } from "../../catalog/workspace";
import { ErpHeader } from "../erp-header";
import { ErpNavigation, erpWorkspaceLayout } from "../erp-navigation";

export const metadata: Metadata = { title: "상품·SKU 관리 · SOLOERP" };

export default async function CatalogPage() {
  const session = await loadStaffSession();
  if (session.kind === "signed-out") redirect("/login");

  return (
    <article className="flex min-h-dvh w-full flex-col bg-dashboard-canvas">
      <ErpHeader staff={session.kind === "signed-in" ? session.staff : undefined} />
      <div className={erpWorkspaceLayout}>
        <ErpNavigation current="catalog" />
        {session.kind === "signed-in" ? <CatalogWorkspace /> : (
          <main className="min-w-0 px-4 py-[27px] sm:px-[25px]">
            <h1 className="text-[26px] font-bold">세션 확인 실패</h1>
            <p role="alert" className="mt-2 text-sm text-muted">{CONNECTION_ERROR}</p>
            <Link href="/catalog" className="mt-4 inline-block text-sm font-bold text-brand underline">다시 확인</Link>
          </main>
        )}
      </div>
    </article>
  );
}
