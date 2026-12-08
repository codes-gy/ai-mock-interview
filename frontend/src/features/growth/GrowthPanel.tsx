"use client";

import { useEffect, useId, useState } from "react";
import { api, type Schemas } from "@/lib/api/client";
import { toUserMessage } from "@/lib/errors";
import { useElementWidth } from "@/lib/useElementWidth";

export type Growth = Schemas["GrowthView"];

export const GROWTH_MESSAGES = {
  empty: "평가가 끝난 면접이 아직 없습니다. 면접을 마치면 점수 추이가 여기에 나옵니다.",
  noWeak: "최근 면접에서 3점 미만인 역량이 없습니다.",
  weakIntro: "최근 면접 평균이 3점 미만인 역량입니다. 다음 면접에서 이 역량을 묻는 질문이 먼저 나옵니다.",
} as const;

async function getGrowth(): Promise<Growth> {
  const { data, error, response } = await api.GET("/api/growth");
  if (response.ok) return data as Growth;
  throw error ?? new Error(`HTTP ${response.status}`);
}

/** 차트 높이(px). 폭은 칸 너비를 따라가서 넓은 화면에서도 높이가 커지지 않는다 */
const HEIGHT = 200;
const PAD = 24;

/**
 * 회차별 총점 추이 (REQ-GRW-01). 차트 라이브러리 없이 SVG로 그린다.
 * 차트는 보조 수단이라 같은 값을 표로도 보여 준다(화면 낭독기는 표를 읽는다, 차트에는 요약 문장).
 */
function TrendChart({ sessions }: { sessions: Growth["sessions"] }) {
  const { ref, width: WIDTH } = useElementWidth(320);
  const n = sessions.length;
  const x = (i: number) => (n === 1 ? WIDTH / 2 : PAD + (i * (WIDTH - PAD * 2)) / (n - 1));
  const y = (score: number) => HEIGHT - PAD - (score / 100) * (HEIGHT - PAD * 2);
  const points = sessions.map((s, i) => `${x(i)},${y(Number(s.totalScore))}`).join(" ");
  const first = Number(sessions[0].totalScore).toFixed(2);
  const last = Number(sessions[n - 1].totalScore).toFixed(2);
  return (
    <div ref={ref} className="w-full">
      <svg
        viewBox={`0 0 ${WIDTH} ${HEIGHT}`}
        width={WIDTH}
        height={HEIGHT}
        role="img"
        aria-label={`총점 추이: ${n}회, 1회차 ${first}점에서 ${n}회차 ${last}점`}
        className="block max-w-full text-primary"
      >
        {[0, 50, 100].map((v) => (
          <line key={v} x1={PAD} y1={y(v)} x2={WIDTH - PAD} y2={y(v)} className="stroke-zinc-200 dark:stroke-zinc-800" strokeDasharray={v === 0 ? undefined : "3 4"} />
        ))}
        {n > 1 && <polygon points={`${x(0)},${y(0)} ${points} ${x(n - 1)},${y(0)}`} fill="currentColor" fillOpacity={0.08} />}
        {n > 1 && <polyline points={points} fill="none" stroke="currentColor" strokeWidth={2.5} strokeLinejoin="round" strokeLinecap="round" />}
        {sessions.map((s, i) => (
          <circle key={s.interviewId} cx={x(i)} cy={y(Number(s.totalScore))} r={4.5} className="fill-white dark:fill-zinc-900" stroke="currentColor" strokeWidth={2.5} />
        ))}
      </svg>
    </div>
  );
}

/** 가장 최근 회차 점수와 첫 회차 대비 변화 */
function LatestScore({ sessions }: { sessions: Growth["sessions"] }) {
  const last = Number(sessions[sessions.length - 1].totalScore);
  const diff = last - Number(sessions[0].totalScore);
  return (
    <p className="flex items-baseline gap-2 text-sm text-muted">
      최근
      <span className="text-2xl font-extrabold text-zinc-900 tabular-nums dark:text-zinc-100">{last.toFixed(2)}</span>
      {sessions.length > 1 && (
        <span className={diff >= 0 ? "font-semibold text-good dark:text-emerald-300" : "font-semibold text-red-600"}>
          {diff >= 0 ? "+" : ""}
          {diff.toFixed(2)}
        </span>
      )}
    </p>
  );
}

/** 대시보드의 성장 추적 (REQ-GRW-01, 02): 총점 추이 차트와 표, 역량별 추이, 약한 역량 */
export function GrowthPanel() {
  const [growth, setGrowth] = useState<Growth | null>(null);
  const [error, setError] = useState<string | null>(null);
  const titleId = useId();

  useEffect(() => {
    let active = true;
    getGrowth()
      .then((g) => active && setGrowth(g))
      .catch((e: unknown) => active && setError(toUserMessage(e)));
    return () => {
      active = false;
    };
  }, []);

  return (
    <section aria-labelledby={titleId} className="card flex flex-col gap-5 p-6">
      <div className="flex items-baseline justify-between gap-3">
        <h2 id={titleId} className="text-lg font-bold">
          점수 추이
        </h2>
        {growth && growth.sessions.length > 0 && <LatestScore sessions={growth.sessions} />}
      </div>
      {error && (
        <p role="alert" className="text-sm text-red-600">
          {error}
        </p>
      )}
      {!growth && !error && <p className="text-sm text-muted">불러오고 있습니다…</p>}
      {growth && growth.sessions.length === 0 && <p className="text-sm text-muted">{GROWTH_MESSAGES.empty}</p>}
      {growth && growth.sessions.length > 0 && (
        <>
          <TrendChart sessions={growth.sessions} />
          {/* 회차가 쌓여도 카드가 길어지지 않게 표 높이를 제한하고 그 안에서 스크롤한다 */}
          <div className="max-h-64 overflow-auto rounded-xl ring-1 ring-line">
          <table className="growth-table w-full text-left text-sm tabular-nums">
            <caption className="sr-only">회차별 총점과 등급</caption>
            <thead>
              <tr>
                <th scope="col">회차</th>
                <th scope="col">총점</th>
                <th scope="col">등급</th>
                <th scope="col">면접 종료</th>
              </tr>
            </thead>
            <tbody>
              {growth.sessions.map((s) => (
                <tr key={s.interviewId}>
                  <th scope="row">{s.round}회차</th>
                  <td>{Number(s.totalScore).toFixed(2)}</td>
                  <td>{s.grade}</td>
                  <td>{new Date(s.completedAt).toLocaleDateString("ko-KR", { timeZone: "Asia/Seoul" })}</td>
                </tr>
              ))}
            </tbody>
          </table>
          </div>

          <div className="overflow-x-auto rounded-xl ring-1 ring-line">
          <table className="growth-table w-full text-left text-sm tabular-nums">
            <caption className="px-4 pt-3 pb-1 text-left text-sm font-bold">역량별 점수 (1–5)</caption>
            <thead>
              <tr>
                <th scope="col">역량</th>
                {growth.sessions.map((s) => (
                  <th key={s.round} scope="col">
                    {s.round}회차
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {growth.competencyTrends.map((t) => (
                <tr key={t.competencyName}>
                  <th scope="row">{t.competencyName}</th>
                  {growth.sessions.map((s) => {
                    const p = t.points.find((q) => q.round === s.round);
                    return <td key={s.round}>{p ? Number(p.score).toFixed(2) : "-"}</td>;
                  })}
                </tr>
              ))}
            </tbody>
          </table>
          </div>

          <div aria-label="약한 역량" role="region" className="flex flex-col gap-1.5 rounded-xl bg-zinc-50 p-4 text-sm dark:bg-zinc-800">
            <h3 className="font-bold">약한 역량</h3>
            {growth.weakCompetencies.length === 0 ? (
              <p className="text-muted">{GROWTH_MESSAGES.noWeak}</p>
            ) : (
              <>
                <p className="text-muted">{GROWTH_MESSAGES.weakIntro}</p>
                <ul className="list-disc pl-5">
                  {growth.weakCompetencies.map((w) => (
                    <li key={w.competencyName}>
                      {w.competencyName}: 최근 {w.sampleCount}회 평균 {Number(w.average).toFixed(2)}점
                    </li>
                  ))}
                </ul>
              </>
            )}
          </div>
        </>
      )}
    </section>
  );
}
