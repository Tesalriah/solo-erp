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
        {children}
      </body>
    </html>
  );
}
