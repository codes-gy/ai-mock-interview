import type { Metadata } from "next";
import { InterviewStartForm } from "@/features/interviews/InterviewStartForm";

export const metadata: Metadata = { title: "면접 시작 | AI 모의면접" };

export default function NewInterviewPage() {
  return <InterviewStartForm />;
}
