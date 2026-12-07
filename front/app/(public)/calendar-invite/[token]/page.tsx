import type { Metadata } from "next";
import { CalendarInviteLinkScreen } from "@/features/calendar/components/CalendarInviteLinkScreen";

export const metadata: Metadata = { title: "캘린더 초대", robots: { index: false } };

export const instant = false;

export default async function Page({ params }: PageProps<"/calendar-invite/[token]">) {
  const { token } = await params;
  return <CalendarInviteLinkScreen token={token} />;
}
