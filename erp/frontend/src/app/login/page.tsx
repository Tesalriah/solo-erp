import type { Metadata } from "next";
import { redirect } from "next/navigation";

import { LoginForm } from "../../auth/login-form";
import { loadStaffSession } from "../../auth/server";
import { ErpHeader } from "../erp-header";

export const metadata: Metadata = { title: "직원 로그인 · SOLOERP" };

export default async function LoginPage() {
  if ((await loadStaffSession()).kind === "signed-in") redirect("/");

  return (
    <>
      <ErpHeader />
      <main className="mx-auto w-full max-w-[1040px] px-6 py-7 sm:py-9">
        <h1 className="text-[26px] leading-[1.3] font-bold">직원 로그인</h1>
        <p className="mt-1 text-sm leading-relaxed text-muted">니즈패션 ERP 운영</p>
        <div className="mx-auto mt-7 max-w-[475px]">
          <LoginForm />
        </div>
      </main>
    </>
  );
}
