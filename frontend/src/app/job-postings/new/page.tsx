import type { Metadata } from "next";
import { JobPostingForm } from "@/features/job-postings/JobPostingForm";

export const metadata: Metadata = { title: "공고 등록 | AI 모의면접" };

export default function NewJobPostingPage() {
  return <JobPostingForm />;
}
