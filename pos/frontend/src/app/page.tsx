const areas = [
  { title: "거래", description: "매장 판매와 모의 결제" },
  { title: "영수증", description: "ERP 반영 확인 후 거래 조회" },
  { title: "반품", description: "매장 판매 기준 취소·반품" },
];

export default function Home() {
  return (
    <main className="mx-auto max-w-4xl px-6 py-[clamp(2rem,9vw,6rem)] leading-normal">
      <p className="mb-4 w-fit rounded-md bg-brand-soft px-2.5 py-1 font-bold text-brand">매장 POS</p>
      <h1 className="text-[clamp(2.4rem,8vw,4rem)] font-bold tracking-[-0.06em]">니즈패션 POS</h1>
      <p className="mt-3 mb-12 text-muted">매장의 판매, 영수증과 반품을 관리합니다.</p>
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
