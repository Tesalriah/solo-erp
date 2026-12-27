"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { CartView, Orders } from "./cart-orders";
import { Checkout } from "./checkout";
import { Products } from "./products";
import { explain, json, shop, ShopError, type Cart, type Member } from "./shop-api";

type Screen = "products" | "account" | "cart" | "orders" | "checkout";

function Account({ onSignedIn }: { onSignedIn: (member: Member) => void }) {
  const [register, setRegister] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    const values = new FormData(event.currentTarget);
    const credentials = { email: String(values.get("email") ?? "").trim(), password: String(values.get("password") ?? "") };
    const payload = register ? { ...credentials, displayName: String(values.get("displayName") ?? "").trim() } : credentials;
    setBusy(true);
    setMessage("");
    try {
      onSignedIn(await shop<Member>(register ? "members" : "auth/sessions", json("POST", payload)));
    } catch (error) {
      setMessage(explain(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div>
      <h1 className="text-[26px] font-bold">{register ? "회원 가입" : "회원 로그인"}</h1>
      <p className="mb-5 mt-1 text-sm text-muted">니즈패션 온라인 스토어</p>
      <div className="grid items-start gap-4 sm:grid-cols-[3fr_2fr]">
      <form className="shop-panel grid gap-3" onSubmit={submit}>
        {message && <p className="text-sm text-red-800" role="alert">{message}</p>}
        {register && <label className="grid gap-1 text-sm">이름
          <input className="shop-input" name="displayName" autoComplete="name" maxLength={160} required />
        </label>}
        <label className="grid gap-1 text-sm">이메일
          <input className="shop-input" type="email" name="email" autoComplete="email" maxLength={254} required />
        </label>
        <label className="grid gap-1 text-sm">비밀번호
          <input className="shop-input" type="password" name="password" maxLength={128} minLength={register ? 12 : undefined}
            autoComplete={register ? "new-password" : "current-password"} required />
        </label>
        {register && <p className="text-xs text-muted">비밀번호를 12자 이상 입력하세요.</p>}
        <button className="shop-button" disabled={busy}>{register ? "가입하기" : "로그인"}</button>
        <button className="shop-link text-sm" type="button" disabled={busy} onClick={() => { setRegister(!register); setMessage(""); }}>
          {register ? "로그인으로 돌아가기" : "회원 가입"}
        </button>
      </form>
      <aside className="shop-panel bg-brand-soft">
        <h2 className="text-sm font-bold">회원 주문</h2>
        <p className="mt-2 text-sm text-muted">로그인하면 장바구니를 저장하고 내 주문을 확인할 수 있습니다.</p>
      </aside>
      </div>
    </div>
  );
}

export function ShopWorkspace({ initialScreen, initialOrderId = null }: { initialScreen: Screen; initialOrderId?: string | null }) {
  const [screen, setScreen] = useState<Screen>(initialScreen);
  const router = useRouter();
  const [resume, setResume] = useState<Screen>("products");
  const [member, setMember] = useState<Member | null>(null);
  const [checked, setChecked] = useState(false);
  const [productId, setProductId] = useState<string | null>(null);
  const orderId = initialOrderId;
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const request = new AbortController();
    void shop<Member>("auth/session", { signal: request.signal }).then((current) => {
      if (!request.signal.aborted) setMember(current);
    }).catch(() => {
      if (!request.signal.aborted) setMember(null);
    }).finally(() => {
      if (!request.signal.aborted) setChecked(true);
    });
    return () => request.abort();
  }, []);

  const onAuthError = useCallback((error: unknown) => {
    if (!(error instanceof ShopError) || error.status !== 401) return false;
    setMember(null);
    setNotice("로그인이 만료됐습니다. 다시 로그인해 주세요.");
    return true;
  }, []);


  async function add(sku: string, quantity: number) {
    setNotice("");
    if (!member) {
      setResume("products");
      setNotice("장바구니를 사용하려면 로그인해 주세요.");
      setScreen("account");
      return false;
    }
    if (sessionStorage.getItem("shop-order-attempt:" + member.memberId)) {
      setNotice("이전 주문 결과를 확인한 다음 장바구니를 변경할 수 있습니다.");
      router.push("/cart");
      return false;
    }
    try {
      const cart = await shop<Cart>("cart");
      const count = (cart.items.find((item) => item.skuId === sku)?.quantity ?? 0) + quantity;
      if (count > 2147483647) {
        setNotice("장바구니에 담을 수 있는 수량을 초과했습니다.");
        return false;
      }
      await shop<Cart>("cart/items/" + encodeURIComponent(sku), json("PUT", { quantity: count }));
      router.push("/cart");
      return true;
    } catch (error) {
      if (onAuthError(error)) {
        setResume("products");
        setScreen("account");
      } else setNotice(explain(error));
      return false;
    }
  }

  async function logout() {
    setBusy(true);
    try {
      await shop<void>("auth/session", { method: "DELETE" });
      setMember(null);
      setProductId(null);
      setNotice("");
      setScreen("products");
      router.push("/");
    } catch (error) {
      if (!onAuthError(error)) setNotice(explain(error));
    } finally {
      setBusy(false);
    }
  }

  const protectedScreen = screen === "cart" || screen === "orders" || screen === "checkout";
  const account = screen === "account" || (checked && protectedScreen && !member);

  return (
    <>
      <header className="min-h-[62px] border-b border-outline bg-white">
        <div className="flex min-h-[62px] flex-wrap items-center justify-between gap-3 px-6 py-3 text-sm">
          <Link href="/" className="text-lg font-bold" onClick={() => { setProductId(null); setScreen("products"); }}>니즈패션</Link>
          <nav aria-label="쇼핑몰" className="flex flex-wrap gap-x-4 gap-y-2 font-semibold text-muted">
            {([["products", "/", "상품"], ["cart", "/cart", "장바구니"], ["orders", "/orders", "주문 · 반품"]] as const).map(([item, href, title]) => {
              const active = screen === item || (item === "cart" && screen === "checkout");
              return <Link href={href} key={item} className={active ? "shop-link" : "hover:text-brand"}
                aria-current={active ? "page" : undefined} onClick={() => {
                  setNotice("");
                  if (item === "products" && initialScreen === "products") { setProductId(null); setScreen("products"); }
                }}>{title}</Link>;
            })}
            {!member && <Link href="/account" className={screen === "account" ? "shop-link" : "hover:text-brand"}>로그인</Link>}
          </nav>
          {member ? <div className="flex flex-wrap items-center gap-2"><span>{member.displayName}</span>
            <button className="shop-link" onClick={logout} disabled={busy}>로그아웃</button>
          </div> : <span className="text-muted">온라인 스토어</span>}
        </div>
      </header>
      <main className="mx-auto max-w-[1140px] px-6 py-7">
        {notice && <p role="status" className="mb-4 rounded-md bg-brand-soft p-3 text-sm">{notice}</p>}
        {screen === "products" && <Products selected={productId} onSelect={setProductId} onAdd={add} />}
        {protectedScreen && !checked && <p role="status" className="text-sm text-muted">로그인 상태를 확인하고 있습니다.</p>}
        {account && <Account onSignedIn={(current) => {
          setMember(current);
          setNotice("");
          if (initialScreen === "account") router.push("/");
          else setScreen(screen === "account" ? resume : screen);
        }} />}
        {member && screen === "cart" && <CartView memberId={member.memberId} onAuthError={onAuthError}
          onOrder={(id) => router.push("/orders/" + id + "/checkout")} />}
        {member && screen === "orders" && <Orders orderId={orderId} memberId={member.memberId} onAuthError={onAuthError} />}
        {member && screen === "checkout" && orderId && <Checkout orderId={orderId} memberId={member.memberId} onAuthError={onAuthError} />}
      </main>
    </>
  );
}
