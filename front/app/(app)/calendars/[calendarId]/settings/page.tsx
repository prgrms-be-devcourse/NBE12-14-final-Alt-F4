import type { Metadata } from "next";
import { CalendarSettingsScreen } from "@/features/calendar/components/CalendarSettingsScreen";

export const metadata: Metadata = { title: "캘린더 설정" };

// 로그인 확인 전에는 AuthGuard가 이 페이지 대신 로딩을 그린다 (instant 검사 제외)
export const instant = false;

export default async function CalendarSettingsPage({ params }: PageProps<"/calendars/[calendarId]/settings">) {
  const { calendarId } = await params;
  return <CalendarSettingsScreen calendarId={calendarId} />;
}
