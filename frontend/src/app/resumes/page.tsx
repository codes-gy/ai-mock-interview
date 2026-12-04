import type { Metadata } from "next";
import { ResumeList } from "@/features/resumes/ResumeList";

export const metadata: Metadata = { title: "이력서 | AI 모의면접" };

export default function ResumesPage() {
  return <ResumeList />;
}
