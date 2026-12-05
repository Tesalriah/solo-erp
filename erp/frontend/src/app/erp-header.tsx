import type { StaffSession } from "../auth/contract";
import { LogoutButton } from "../auth/logout-button";

export function ErpHeader({ staff }: { staff?: StaffSession }) {
  return (
    <header className="border-b border-outline bg-white">
      <div className={`mx-auto flex min-h-[62px] w-full items-center justify-between gap-3 py-3 ${staff ? "px-[23px]" : "max-w-[1040px] px-6"}`}>
        <a href="/" className="text-[17px] leading-relaxed font-extrabold tracking-[0.015em] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand">
          SOLOERP
        </a>
        {staff ? (
          <details className="relative">
            <summary
              aria-label="ERP 운영 계정 메뉴"
              className="cursor-pointer list-none rounded px-1 text-xs font-bold text-muted outline-brand marker:hidden [&::-webkit-details-marker]:hidden"
            >
              ERP 운영
            </summary>
            <div className="absolute right-0 z-10 mt-3 w-56 rounded-lg border border-outline bg-white p-4 text-sm shadow-md">
              <p className="font-bold">{staff.displayName}</p>
              <dl className="my-3 grid gap-2">
                <div>
                  <dt className="text-xs font-bold text-muted">역할</dt>
                  <dd className="mt-0.5 break-words">{staff.roles.join(", ") || "배정된 역할 없음"}</dd>
                </div>
                <div>
                  <dt className="text-xs font-bold text-muted">소속 장소</dt>
                  <dd className="mt-0.5 break-words">{staff.locationIds.join(", ") || "배정된 장소 없음"}</dd>
                </div>
              </dl>
              <LogoutButton />
            </div>
          </details>
        ) : <span className="text-xs font-bold text-muted">ERP 운영</span>}
      </div>
    </header>
  );
}
