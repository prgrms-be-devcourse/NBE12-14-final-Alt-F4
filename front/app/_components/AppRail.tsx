"use client";

import { CalendarDays, Compass, LogIn, Share2, Shield, Users } from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, type ComponentType } from "react";
import { useMe, useSessionStatus } from "@/features/auth/hooks";
import { NotificationBell } from "@/features/notification/components/NotificationBell";
import { useLogout } from "@/features/auth/useLogout";
import { LogoutErrorDialog } from "@/features/auth/components/LogoutErrorDialog";
import { restoreSession } from "@/shared/api/session";
import { cn } from "@/shared/lib/cn";
import { useCopyMessage } from "@/shared/ui/CopyButton";
import { MenuButton } from "@/shared/ui/MenuButton";

const menus: { href: string; label: string; icon: ComponentType<{ className?: string; "aria-hidden"?: boolean }> }[] = [
  { href: "/calendar", label: "캘린더", icon: CalendarDays },
  { href: "/rooms", label: "조율", icon: Users },
  { href: "/my-shares", label: "공유", icon: Share2 },
  { href: "/explore", label: "탐색", icon: Compass },
];

// 왼쪽 아이콘 줄 (디자인 기준: 앱 이동은 여기, 화면 위쪽은 각 화면의 툴바가 쓴다)
// 로그인한 화면과 로그인 없이 보는 화면(둘러보기 등)이 같이 쓴다
// 로그인 없이 보는 화면에서는 쿠키로 로그인 상태를 복구해 보고, 로그인하지 않았으면 로그인 버튼을 보인다
// 좁은 화면(md 미만)에서는 화면 아래 가로 탭 줄이 된다 (로고·빈칸은 숨기고 메뉴·알림·내 메뉴를 한 줄에)
export function AppRail() {
  const pathname = usePathname();
  const router = useRouter();
  const status = useSessionStatus();
  const me = useMe();
  const { logout, pending, error: logoutError, clearError: clearLogoutError } = useLogout();

  useEffect(() => {
    if (status === "unknown") void restoreSession();
  }, [status]);

  const { message: copyMessage, copy } = useCopyMessage("태그를 복사했어요");

  const nickname = me.data?.nickname || "";
  const tag = me.data?.tag || "";
  const canManage = status === "authenticated" && me.isSuccess && me.data.isAdmin === true;
  const visibleMenus = canManage ? [...menus, { href: "/admin", label: "관리", icon: Shield }] : menus;
  return (
    <nav aria-label="앱 메뉴" className="flex w-[72px] shrink-0 flex-col items-center gap-1.5 border-r border-line bg-white py-4 max-md:w-full max-md:flex-row max-md:gap-0.5 max-md:border-r-0 max-md:border-t max-md:px-1.5 max-md:pb-[max(6px,env(safe-area-inset-bottom))] max-md:pt-1.5">
      <Link
        href={status === "authenticated" ? "/calendar" : "/"}
        aria-label="Live Calendar 처음으로"
        className="mb-4 flex h-9 w-9 items-center max-md:hidden justify-center rounded-[10px] bg-brand text-white outline-none focus-visible:ring-[3px] focus-visible:ring-brand/30"
      >
        <CalendarDays className="h-5 w-5" aria-hidden />
      </Link>
      {visibleMenus.map(({ href, label, icon: Icon }) => {
        const active = pathname.startsWith(href);
        return (
          <Link
            key={href}
            href={href}
            aria-current={active ? "page" : undefined}
            className={cn(
              "flex w-14 flex-col items-center gap-1 rounded-xl py-2 text-[11px] outline-none focus-visible:ring-[3px] focus-visible:ring-brand/30 max-md:w-auto max-md:min-w-0 max-md:flex-1",
              active ? "bg-brand-soft font-semibold text-brand-ink" : "font-medium text-zinc-600 hover:bg-zinc-100",
            )}
          >
            <Icon className="h-5 w-5" aria-hidden />
            {label}
          </Link>
        );
      })}
      <div className="flex-1 max-md:hidden" />
      {status === "authenticated" ? (
        <>
          <NotificationBell />
          <div className="relative mt-1.5 max-md:mx-1.5 max-md:mt-0">
            <MenuButton
              ariaLabel={nickname ? `${nickname} 메뉴` : "내 메뉴"}
              label={<span aria-hidden>{nickname.slice(0, 1) || "나"}</span>}
              className="h-9 w-9 rounded-full bg-[#dde5ff] text-[13px] font-bold text-brand-ink outline-none hover:brightness-95 focus-visible:ring-[3px] focus-visible:ring-brand/30"
              items={[
                // 내 태그: 다른 사람이 나를 조율방에 초대할 때 쓴다 (복사 값은 태그만)
                ...(tag
                  ? [
                      { type: "heading" as const, label: `${nickname}#${tag}` },
                      { label: "내 태그 복사", onSelect: () => void copy(tag) },
                    ]
                  : []),
                { label: "내 설정", onSelect: () => router.push("/settings") },
                { label: "휴지통", onSelect: () => router.push("/trash") },
                { type: "separator" },
                { label: pending ? "로그아웃 중…" : "로그아웃", onSelect: () => void logout() },
              ]}
            />
            {/* 메뉴는 누르면 닫히므로 복사 결과는 아이콘 옆에 잠깐 보인다 */}
            <span
              role="status"
              className={cn(
                "pointer-events-none absolute bottom-0 left-full z-50 ml-2 whitespace-nowrap max-md:bottom-full max-md:left-auto max-md:right-0 max-md:mb-2 max-md:ml-0 rounded-full bg-foreground px-3 py-2 text-xs font-medium text-white shadow-pop",
                !copyMessage && "sr-only",
              )}
            >
              {copyMessage?.text ?? ""}
            </span>
          </div>
        </>
      ) : status === "anonymous" ? (
        <Link
          href="/login"
          className="flex w-14 flex-col items-center gap-1 rounded-xl py-2 text-[11px] font-semibold text-brand hover:bg-brand-soft max-md:w-auto max-md:flex-1"
        >
          <LogIn className="h-5 w-5" aria-hidden />
          로그인
        </Link>
      ) : null}
      <LogoutErrorDialog error={logoutError} pending={pending} onRetry={() => void logout()} onClose={clearLogoutError} />
    </nav>
  );
}
