"use client";

import { useRef, useState } from "react";
import { CONNECTION_ERROR, signOut } from "./client";

export function LogoutButton() {
  const active = useRef(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState(false);

  async function logout() {
    if (active.current) return;
    active.current = true;
    setPending(true);
    setError(false);

    try {
      await signOut();
      window.location.replace("/login");
    } catch {
      setError(true);
      active.current = false;
      setPending(false);
    }
  }

  return (
    <div className="flex flex-col items-start gap-2 sm:items-end">
      <button
        type="button"
        disabled={pending}
        onClick={logout}
        className="rounded-md border border-field bg-white px-3 py-2 text-sm font-bold text-brand hover:bg-brand-soft focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand disabled:cursor-wait disabled:opacity-65"
      >
        {pending ? "로그아웃 중…" : "로그아웃"}
      </button>
      {error && <p role="alert" className="text-sm text-danger">{CONNECTION_ERROR}</p>}
    </div>
  );
}
