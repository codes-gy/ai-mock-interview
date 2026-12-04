import type { Metadata } from "next";
import { JobPostingList } from "@/features/job-postings/JobPostingList";

export const metadata: Metadata = { title: "채용 공고 | AI 모의면접" };

export default function JobPostingsPage() {
  return <JobPostingList />;
}
