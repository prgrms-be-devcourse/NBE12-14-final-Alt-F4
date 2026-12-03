import type { Metadata } from "next";
import { ExploreHomeAdminScreen } from "@/features/share/components/ExploreHomeAdminScreen";

export const metadata: Metadata = { title: "관리" };
export const instant = false;

export default function AdminPage() {
  return <ExploreHomeAdminScreen />;
}
