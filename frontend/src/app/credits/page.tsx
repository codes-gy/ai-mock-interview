import type { Metadata } from "next";
import { CreditsView } from "@/features/credit/CreditsView";

export const metadata: Metadata = { title: "이용권 | AI 모의면접" };

export default function CreditsPage() {
  return <CreditsView />;
}
