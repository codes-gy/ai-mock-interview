"use client";

import { useEffect, useRef, useState } from "react";
import type { Schemas } from "@/lib/api/client";

type Day = Schemas["AdminMetricsView"]["days"][number];

/*
 * 일별 면접 시작과 완료 (REQ-ADM-01). 날짜마다 두 막대를 나란히 둔다.
 * 색: 시작은 파랑, 완료는 청록. dataviz 검증 스크립트로 라이트(#ffffff)와 다크(#1b2028) 바탕 모두 통과했다.
 * 청황 색각 구분은 하한 구간이라 색만 쓰지 않는다: 나란한 위치, 범례, 마우스 설명, 아래의 일별 지표 표.
 */
const SERIES = [
  { key: "interviewsStarted", label: "면접 시작", className: "fill-[#2f6bff] dark:fill-[#5b8cff]", swatch: "bg-[#2f6bff] dark:bg-[#5b8cff]" },
  { key: "interviewsCompleted", label: "면접 완료", className: "fill-[#00a383] dark:fill-[#00b894]", swatch: "bg-[#00a383] dark:bg-[#00b894]" },
] as const;

const H = 220;
const PAD = { top: 12, right: 8, bottom: 28, left: 32 };

/** 눈금 상한: 최댓값보다 크거나 같은 보기 좋은 수 */
function niceMax(v: number) {
  if (v <= 4) return 4;
  const step = 10 ** Math.floor(Math.log10(v));
  return Math.ceil(v / step) * step;
}

/** 차트를 실제로 그리는 폭(px). 그림 좌표를 화면 폭과 맞춰서 좁은 화면에서도 글자가 작아지지 않는다 */
function useWidth() {
  const ref = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(720);
  useEffect(() => {
    const el = ref.current;
    if (!el || typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(([entry]) => setWidth(Math.max(280, Math.round(entry.contentRect.width))));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);
  return { ref, width };
}

export function DailyInterviewsChart({ days }: { days: Day[] }) {
  const [hover, setHover] = useState<number | null>(null);
  const { ref, width: W } = useWidth();
  const max = niceMax(Math.max(0, ...days.flatMap((d) => [d.interviewsStarted, d.interviewsCompleted])));
  const plotW = W - PAD.left - PAD.right;
  const plotH = H - PAD.top - PAD.bottom;
  const slot = plotW / Math.max(1, days.length);
  const gap = 2; // 막대 사이 바탕색 간격
  const barW = Math.max(2, Math.min(18, (slot * 0.7 - gap) / 2));
  const y = (v: number) => PAD.top + plotH - (v / max) * plotH;
  const ticks = [0, max / 2, max];
  // 날짜가 많으면 아래 날짜 표시를 건너뛴다
  const labelEvery = Math.ceil(days.length / Math.max(3, Math.floor(W / 80)));
  const total = (key: (typeof SERIES)[number]["key"]) => days.reduce((n, d) => n + d[key], 0);
  const hovered = hover === null ? null : days[hover];

  return (
    <div className="flex flex-col gap-3">
      <ul aria-label="범례" className="flex flex-wrap gap-4 text-sm">
        {SERIES.map((s) => (
          <li key={s.key} className="flex items-center gap-2">
            <span aria-hidden="true" className={`size-3 rounded-sm ${s.swatch}`} />
            {s.label}
            <span className="text-muted tabular-nums">합계 {total(s.key)}</span>
          </li>
        ))}
      </ul>
      <div ref={ref} className="relative" onMouseLeave={() => setHover(null)}>
        <svg
          viewBox={`0 0 ${W} ${H}`}
          className="w-full"
          role="img"
          aria-label={`일별 면접 막대 그래프: ${days.length}일 동안 시작 ${total("interviewsStarted")}회, 완료 ${total("interviewsCompleted")}회. 날짜별 값은 아래 일별 지표 표에 있다`}
        >
          {ticks.map((v) => (
            <g key={v}>
              <line x1={PAD.left} x2={W - PAD.right} y1={y(v)} y2={y(v)} className="stroke-zinc-200 dark:stroke-zinc-700" strokeDasharray={v === 0 ? undefined : "3 4"} />
              <text x={PAD.left - 8} y={y(v)} dy="0.32em" textAnchor="end" className="fill-zinc-500 text-[11px] dark:fill-zinc-400">
                {Number.isInteger(v) ? v : v.toFixed(1)}
              </text>
            </g>
          ))}
          {days.map((d, i) => {
            const cx = PAD.left + slot * i + slot / 2;
            return (
              <g key={d.date}>
                {hover === i && <rect x={cx - slot / 2} y={PAD.top} width={slot} height={plotH} className="fill-zinc-100 dark:fill-zinc-800" />}
                {SERIES.map((s, k) => {
                  const v = d[s.key];
                  const top = y(v);
                  const h = Math.max(0, PAD.top + plotH - top);
                  const x = cx - barW - gap / 2 + k * (barW + gap);
                  if (h === 0) return null;
                  // 위쪽만 둥글게, 아래는 기준선에 붙인다
                  const r = Math.min(4, barW / 2, h);
                  return (
                    <path
                      key={s.key}
                      d={`M${x},${top + h} V${top + r} Q${x},${top} ${x + r},${top} H${x + barW - r} Q${x + barW},${top} ${x + barW},${top + r} V${top + h} Z`}
                      className={s.className}
                    />
                  );
                })}
                {i % labelEvery === 0 && (
                  <text x={cx} y={H - 8} textAnchor="middle" className="fill-zinc-500 text-[11px] dark:fill-zinc-400">
                    {d.date.slice(5)}
                  </text>
                )}
                {/* 마우스를 올리는 칸은 막대보다 넓게 날짜 칸 전체로 잡는다 */}
                <rect x={cx - slot / 2} y={PAD.top} width={slot} height={plotH} fill="transparent" onMouseEnter={() => setHover(i)} />
              </g>
            );
          })}
        </svg>
        {hovered && hover !== null && (
          <div
            aria-hidden="true"
            className="pointer-events-none absolute top-2 z-10 min-w-36 -translate-x-1/2 rounded-xl bg-zinc-900 px-3 py-2 text-xs text-white shadow-lg dark:bg-zinc-100 dark:text-zinc-900"
            style={{ left: `${((PAD.left + slot * hover + slot / 2) / W) * 100}%` }}
          >
            <p className="mb-1 font-bold">{hovered.date}</p>
            {SERIES.map((s) => (
              <p key={s.key} className="flex items-center justify-between gap-3">
                <span className="flex items-center gap-1.5">
                  <span className={`size-2 rounded-sm ${s.swatch}`} />
                  {s.label}
                </span>
                <span className="font-semibold tabular-nums">{hovered[s.key]}</span>
              </p>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
