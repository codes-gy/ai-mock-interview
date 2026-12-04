import type { Metadata } from "next";
import { SettingsView } from "@/features/settings/SettingsView";

export const metadata: Metadata = { title: "설정 | AI 모의면접" };

export default function SettingsPage() {
  return <SettingsView />;
}
