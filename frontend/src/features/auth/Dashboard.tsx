"use client";

import {
  ChevronRight,
  FileText,
  MessageSquareText,
  UserRound,
} from "lucide-react";
import Link from "next/link";
import { useId } from "react";
import { GrowthPanel } from "@/features/growth/GrowthPanel";
import { RequireAuth } from "./RequireAuth";
import { Page } from "@/features/layout/Page";

/** 면접 준비 순서. 이름은 머리말 링크와 겹치지 않게 동작으로 쓴다 */
const STEP_ICONS = [FileText, UserRound, MessageSquareText] as const;

export const START_STEPS = [
  {
    href: "/job-postings/new",
    label: "지원 공고 넣기",
    description: "지원할 채용 공고의 주소를 넣으면 요구 역량을 뽑습니다",
  },
  {
    href: "/resumes/new",
    label: "이력서 올리기",
    description: "선택 사항. 내 경험에서 질문을 만듭니다",
  },
  {
    href: "/interviews/new",
    label: "면접 연습하기",
    description: "질문과 꼬리 질문에 답하고 리포트를 받습니다",
  },
] as const;

/** 로그인 후 첫 화면: 내 정보, 시작 순서, 점수 추이. 지난 면접 목록은 면접 결과 화면에 있다 */
export function Dashboard() {
  const idBase = useId();
  return (
    <RequireAuth>
      {(me) => (
        <Page>
          {/* 이용권 잔액, 로그아웃, 화면 이동은 공통 머리말(AppHeader)에 있다 */}
          <div className="flex min-w-0 flex-col gap-6">
            <section
              aria-label="내 정보"
              className="relative flex flex-col gap-5 overflow-hidden rounded-3xl bg-primary p-6 text-white sm:flex-row sm:items-center sm:justify-between sm:p-8 lg:p-10"
            >
              {/* 장식용 원. 글자 대비에는 영향이 없다 */}
              <span
                aria-hidden="true"
                className="pointer-events-none absolute -top-24 -right-16 size-72 rounded-full bg-white/10"
              />
              <span
                aria-hidden="true"
                className="pointer-events-none absolute -bottom-28 right-40 size-56 rounded-full bg-white/5"
              />
              <div className="relative flex flex-col gap-1.5">
                <h1 className="text-sm font-semibold text-white/80">
                  대시보드
                </h1>
                <p>
                  <span className="text-lg font-bold">{me.email}</span>
                  {me.role === "ADMIN" && (
                    <span className="ml-2 rounded-full bg-white/20 px-2 py-0.5 text-xs font-semibold">
                      운영자
                    </span>
                  )}
                </p>
                {me.isDemo && (
                  <p className="text-sm text-white/80">
                    데모 계정입니다. AI 응답은 미리 정해 둔 가짜 응답을
                    사용합니다.
                  </p>
                )}
                {!me.isDemo && (
                  <p className="text-sm text-white/80">
                    공고와 이력서로 맞춤 질문을 만들고, 꼬리 질문까지 이어지는
                    면접을 연습하세요.
                  </p>
                )}
              </div>
              <Link
                href="/interviews/new"
                className="relative flex w-fit shrink-0 items-center gap-1 rounded-xl bg-white px-5 py-3 font-bold text-primary-700 hover:bg-primary-soft"
              >
                바로 면접 보기
                <ChevronRight aria-hidden="true" className="size-4" />
              </Link>
            </section>
            <nav aria-label="시작하기" className="grid gap-4 sm:grid-cols-3">
              {START_STEPS.map((step, i) => {
                const Icon = STEP_ICONS[i];
                return (
                  // 링크 이름은 제목만 두고 단계와 설명은 보조 설명으로 읽게 한다 (머리말 링크 이름과 겹치지 않게)
                  <Link
                    key={step.href}
                    href={step.href}
                    aria-labelledby={`${idBase}-step-${i}`}
                    aria-describedby={`${idBase}-step-${i}-order ${idBase}-step-${i}-desc`}
                    className="card group flex flex-col gap-3 p-6 transition-shadow hover:shadow-md"
                  >
                    <span className="flex items-center justify-between">
                      <span
                        aria-hidden="true"
                        className="grid size-11 place-items-center rounded-xl bg-primary-soft text-primary-700"
                      >
                        <Icon className="size-5" />
                      </span>
                      <span
                        id={`${idBase}-step-${i}-order`}
                        className="rounded-full bg-zinc-100 px-2.5 py-1 text-xs font-semibold text-muted dark:bg-zinc-800"
                      >
                        {i + 1}단계
                      </span>
                    </span>
                    <span
                      id={`${idBase}-step-${i}`}
                      className="text-[1.05rem] font-bold"
                    >
                      {step.label}
                    </span>
                    <span
                      id={`${idBase}-step-${i}-desc`}
                      className="text-sm leading-relaxed text-muted"
                    >
                      {step.description}
                    </span>
                  </Link>
                );
              })}
            </nav>
            <GrowthPanel />
          </div>
        </Page>
      )}
    </RequireAuth>
  );
}
