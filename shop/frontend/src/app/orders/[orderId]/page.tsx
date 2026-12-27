import { notFound } from "next/navigation";
import { ShopWorkspace } from "../../workspace";
export default async function OrderPage({ params }: { params: Promise<{ orderId: string }> }) {
  const { orderId } = await params;
  if (!/^[1-9][0-9]{0,18}$/.test(orderId)) notFound();
  return <ShopWorkspace initialScreen="orders" initialOrderId={orderId} />;
}
