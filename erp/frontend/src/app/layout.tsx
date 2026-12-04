import type { Metadata } from "next";
import type { ReactNode } from "react";
import "./globals.css";

export const metadata: Metadata = {
  title: "SOLOERP · 니즈패션 ERP",
  description: "본사와 물류센터의 상품, 재고, 구매 업무를 관리합니다.",
};

export default function RootLayout({ children }: { children: ReactNode }) {
  return (
    <html lang="ko">
      <body className="min-h-screen bg-canvas font-sans text-ink scheme-light">
        <header className="border-b border-outline bg-white">
          <div className="mx-auto flex min-h-[62px] w-full max-w-[1040px] items-center justify-between gap-3 px-6 py-3">
            <a href="/" className="text-[17px] leading-relaxed font-extrabold tracking-[0.015em] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand">
              SOLOERP
            </a>
            <span className="text-xs font-bold text-muted">ERP 운영</span>
          </div>
        </header>
        {children}
      </body>
    </html>
  );
}
