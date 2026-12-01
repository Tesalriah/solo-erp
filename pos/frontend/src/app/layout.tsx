import type { Metadata } from "next";
import type { ReactNode } from "react";
import "./globals.css";

export const metadata: Metadata = {
  title: "니즈패션 POS · SOLOERP",
  description: "매장의 판매, 영수증과 반품을 관리합니다.",
};

export default function RootLayout({ children }: { children: ReactNode }) {
  return (
    <html lang="ko">
      <body className="min-h-screen bg-canvas font-sans text-ink scheme-light">{children}</body>
    </html>
  );
}
