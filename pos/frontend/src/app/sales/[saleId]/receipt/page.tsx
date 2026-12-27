import { notFound } from "next/navigation";
import { StoreWorkspace } from "../../../page-shell";

export default async function ReceiptPage({ params }: { params: Promise<{ saleId: string }> }) {
  const { saleId } = await params;
  if (!/^[1-9][0-9]{0,18}$/.test(saleId)) notFound();
  return <StoreWorkspace view="receipt" saleId={saleId} />;
}
