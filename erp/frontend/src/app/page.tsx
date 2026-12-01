const areas = [
  { title: "기준정보", description: "상품·SKU, 거래처, 장소" },
  { title: "재고", description: "재고·예약·이력" },
  { title: "구매·물류", description: "발주·입고·출고·이동" },
];

export default function Home() {
  return (
    <main className="mx-auto max-w-4xl px-6 py-[clamp(2rem,9vw,6rem)] leading-normal">
      <p className="mb-4 w-fit rounded-md bg-brand-soft px-2.5 py-1 font-bold text-brand">ERP 운영</p>
      <h1 className="text-[clamp(2.4rem,8vw,4rem)] font-bold tracking-[-0.06em]">SOLOERP</h1>
      <p className="mt-3 mb-12 text-muted">본사와 물류센터의 상품, 재고, 구매 업무를 관리합니다.</p>
      <section aria-label="업무 범위">
        <h2 className="mb-4 text-lg font-bold">업무 범위</h2>
        <ul className="grid grid-cols-[repeat(auto-fit,minmax(min(100%,12rem),1fr))] gap-3.5">
          {areas.map(({ title, description }) => (
            <li key={title} className="min-h-30 rounded-lg border border-outline bg-white p-4">
              <h3 className="font-bold text-brand">{title}</h3>
              <p className="mt-2 text-muted">{description}</p>
            </li>
          ))}
        </ul>
      </section>
    </main>
  );
}
