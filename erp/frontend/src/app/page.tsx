import { redirect } from "next/navigation";

import { CONNECTION_ERROR } from "../auth/client";
import { loadStaffSession } from "../auth/server";
import { Dashboard } from "../dashboard/dashboard";
import { ErpHeader } from "./erp-header";

export default async function Home() {
  const session = await loadStaffSession();
  if (session.kind === "signed-out") redirect("/login");

  if (session.kind === "unavailable") {
    return (
      <>
        <ErpHeader />
        <main className="mx-auto w-full max-w-[1040px] px-6 py-8">
          <h1 className="text-[26px] font-bold">세션 확인 실패</h1>
          <p role="alert" className="mt-2 text-sm text-muted">{CONNECTION_ERROR}</p>
          <a href="/" className="mt-4 inline-block text-sm font-bold text-brand underline underline-offset-4">다시 확인</a>
        </main>
      </>
    );
  }

  return (
    <article className="flex min-h-dvh w-full flex-col bg-dashboard-canvas">
      <ErpHeader staff={session.staff} />
      <Dashboard />
    </article>
  );
}
