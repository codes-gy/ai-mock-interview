import type { Metadata } from "next";
import { AdminDashboard } from "@/features/admin/AdminDashboard";

export const metadata: Metadata = { title: "운영 대시보드 | AI 모의면접", robots: { index: false } };

export default function AdminPage() {
  return <AdminDashboard />;
}
