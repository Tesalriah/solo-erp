import type { Metadata } from "next";
import type { ReactNode } from "react";
import "./globals.css";

export const metadata: Metadata = {
  title: "니즈패션 · SOLOERP",
  description: "온라인 스토어의 상품, 장바구니와 주문을 관리합니다.",
};

export default function RootLayout({ children }: { children: ReactNode }) {
  return (
    <html lang="ko">
      <body className="min-h-screen bg-canvas font-sans text-ink scheme-light">{children}</body>
    </html>
  );
}
