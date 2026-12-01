import type { Metadata } from "next";
import { ShareManagementScreen } from "@/features/share/components/ShareManagementScreen";

export const metadata: Metadata = { title: "내 공유 페이지" };

export const instant = false;

export default function MySharesPage() {
  return <ShareManagementScreen />;
}
