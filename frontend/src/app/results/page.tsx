import type { Metadata } from "next";
import { ResultsPage } from "@/features/results/ResultsPage";

export const metadata: Metadata = { title: "면접 결과 | AI 모의면접" };

export default function Results() {
  return <ResultsPage />;
}
