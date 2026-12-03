import type { Metadata } from "next";
import { Dashboard } from "@/features/auth/Dashboard";

export const metadata: Metadata = { title: "대시보드 · AI 모의면접" };

export default function DashboardPage() {
  return <Dashboard />;
}
