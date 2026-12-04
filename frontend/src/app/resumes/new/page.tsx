import type { Metadata } from "next";
import { ResumeForm } from "@/features/resumes/ResumeForm";

export const metadata: Metadata = { title: "이력서 등록 | AI 모의면접" };

export default function NewResumePage() {
  return <ResumeForm />;
}
