"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { toUserMessage } from "@/lib/errors";
import { type InterviewSummary, listInterviews } from "./api";

export const STATUS_LABEL: Record<InterviewSummary["status"], string> = {
  READY: "준비",
  IN_PROGRESS: "진행 중",
  COMPLETED: "평가 중",
  EVALUATED: "평가 완료",
  EVAL_FAILED: "평가 실패",
  ABANDONED: "포기",
  EXPIRED: "만료",
  FAILED: "실패",
};

/** 리포트가 있거나 곧 생기는 상태 */
const HAS_REPORT: InterviewSummary["status"][] = ["COMPLETED", "EVALUATED", "EVAL_FAILED"];

export const RECENT_MESSAGES = { empty: "아직 본 면접이 없습니다. 공고를 등록하고 첫 면접을 시작해 보세요." } as const;

/** 대시보드의 최근 면접 (최신 5개). 진행 중이면 이어하기, 끝났으면 리포트로 간다 */
export function RecentInterviews() {
  const [items, setItems] = useState<InterviewSummary[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    listInterviews()
      .then((list) => active && setItems(list.slice(0, 5)))
      .catch((e: unknown) => active && setError(toUserMessage(e)));
    return () => {
      active = false;
    };
  }, []);

  return (
    <section aria-labelledby="recent-interviews" className="card flex flex-col gap-2 p-5">
      <div className="flex items-center justify-between gap-2">
        <h2 id="recent-interviews" className="text-lg font-semibold">
          최근 면접
        </h2>
        <Link href="/results" className="text-sm font-semibold text-primary-700 hover:underline">
          전체 보기
        </Link>
      </div>
      {error && (
        <p role="alert" className="text-sm text-danger">
          {error}
        </p>
      )}
      {!items && !error && <p className="text-sm text-muted">불러오고 있습니다…</p>}
      {items && items.length === 0 && <p className="text-sm text-muted">{RECENT_MESSAGES.empty}</p>}
      {items && items.length > 0 && (
        <ul aria-label="최근 면접 목록" className="flex flex-col divide-y divide-line text-sm">
          {items.map((i) => (
            <li key={i.id} className="flex flex-wrap items-center justify-between gap-2 py-2">
              <span>
                {new Date(i.startedAt).toLocaleDateString("ko-KR", { timeZone: "Asia/Seoul" })}, 질문 {i.questionCount}개,{" "}
                <span className="font-medium">{STATUS_LABEL[i.status]}</span>
              </span>
              {i.status === "IN_PROGRESS" && (
                <Link href={`/interviews/${i.id}`} className="font-semibold text-primary-700 hover:underline">
                  이어서 답하기
                </Link>
              )}
              {HAS_REPORT.includes(i.status) && (
                <Link href={`/interviews/${i.id}/report`} className="font-semibold text-primary-700 hover:underline">
                  리포트 열기
                </Link>
              )}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
