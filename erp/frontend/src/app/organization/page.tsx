import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";

import { CONNECTION_ERROR } from "../../auth/client";
import { loadStaffSession } from "../../auth/server";
import { LocationWorkspace } from "../../location/workspace";
import { ErpHeader } from "../erp-header";
import { ErpNavigation, erpWorkspaceLayout } from "../erp-navigation";

export const metadata: Metadata = { title: "조직 · 장소 · 권한 · SOLOERP" };

export default async function OrganizationPage() {
  const session = await loadStaffSession();
  if (session.kind === "signed-out") redirect("/login");

  return (
    <article className="flex min-h-dvh w-full flex-col bg-dashboard-canvas">
      <ErpHeader staff={session.kind === "signed-in" ? session.staff : undefined} />
      <div className={erpWorkspaceLayout}>
        <ErpNavigation current="organization" />
        {session.kind === "signed-in" ? <LocationWorkspace /> : (
          <main className="min-w-0 px-4 py-[27px] sm:px-[25px]">
            <h1 className="text-[26px] font-bold">세션 확인 실패</h1>
            <p role="alert" className="mt-2 text-sm text-muted">{CONNECTION_ERROR}</p>
            <Link href="/organization" className="mt-4 inline-block text-sm font-bold text-brand underline">다시 확인</Link>
          </main>
        )}
      </div>
    </article>
  );
}
