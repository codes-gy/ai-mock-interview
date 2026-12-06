import {
  BarChart3,
  ChevronDown,
  ClipboardPaste,
  FileText,
  Lock,
  MessageCircleMore,
  MessagesSquare,
  ShieldCheck,
  Sparkles,
  Timer,
} from "lucide-react";
import Link from "next/link";
import { DemoLoginButton } from "@/features/auth/DemoLoginButton";
import { ServerStatus } from "@/features/system/ServerStatus";
import { badgeClass, buttonClass, cx } from "@/lib/ui";

/*
 * 랜딩 페이지(/). 서비스를 처음 보는 사람이 위에서 아래로 읽으며 무엇을 하고, 어떻게 진행되고, 무엇을 받는지 알게 한다.
 * 숫자는 백엔드 정책 값(application.yml의 app.interview, app.credit, 개인정보 보관 기간)과 같다.
 * 미리 보기 카드는 실제 화면의 요소를 줄여 그린 장식이라 화면 읽기에서는 숨긴다.
 */

const FACTS = [
  { value: "최대 2회", label: "질문마다 이어지는 꼬리 질문" },
  { value: "180초", label: "질문 하나의 제한 시간" },
  { value: "3개", label: "가입하면 받는 무료 이용권" },
  { value: "30일", label: "지나면 지우는 이력서 원본" },
] as const;

const STEPS = [
  { icon: ClipboardPaste, title: "공고 붙여 넣기", body: "지원할 공고 본문을 붙여 넣으면 AI가 요구 역량과 중요도를 뽑습니다. 이력서도 올리면 내 경험에서 질문을 만듭니다." },
  { icon: MessagesSquare, title: "면접 보기", body: "질문마다 180초 안에 글이나 말로 답합니다. 답이 부족하면 AI가 그 부분을 다시 파고듭니다." },
  { icon: BarChart3, title: "리포트 받기", body: "역량별 점수와 등급, 질문별 피드백과 개선 답안을 받습니다. 링크로 다른 사람에게 보여 줄 수도 있습니다." },
] as const;

const FAQ = [
  {
    q: "돈이 드나요?",
    a: "가입하면 이용권 3개를 드리고, 면접 한 번에 1개를 씁니다. 충전은 모의 결제라 실제로 돈이 나가지 않습니다. 질문을 만들지 못해 면접이 시작되지 않으면 이용권을 돌려드립니다.",
  },
  {
    q: "데모 계정과 내 계정은 무엇이 다른가요?",
    a: "데모 계정은 가입 없이 둘러보는 공용 계정이라 미리 정해 둔 가짜 AI 응답을 씁니다. 실제 AI 면접은 가입한 내 계정에서 진행됩니다.",
  },
  {
    q: "이력서의 개인정보는 어떻게 다루나요?",
    a: "이름, 연락처, 이메일 같은 정보는 가린 뒤에 AI에 보냅니다. 올린 이력서 원본은 30일이 지나면 자동으로 지우고, 설정에서 언제든 내 데이터를 모두 지울 수 있습니다.",
  },
  {
    q: "말로 답할 수도 있나요?",
    a: "됩니다. 브라우저의 음성 인식으로 말한 내용을 답변 칸에 옮기고, 확인하고 고친 뒤 제출합니다. 질문을 소리로 읽어 주는 기능도 있습니다.",
  },
  {
    q: "공고에 이상한 지시문이 들어 있으면요?",
    a: "공고와 이력서 속 문장은 지시가 아니라 분석할 데이터로만 다룹니다. AI에게 규칙을 바꾸라는 식의 숨은 문장은 찾아서 무력화하고 화면에 알려 줍니다.",
  },
] as const;

export function Landing() {
  return (
    <main className="flex flex-1 flex-col">
      <Hero />
      <Facts />
      <Steps />
      <Features />
      <Faq />
      <FinalCta />
      <Footer />
    </main>
  );
}

function Section({ id, title, lead, children, className }: { id: string; title: string; lead?: string; children: React.ReactNode; className?: string }) {
  return (
    <section aria-labelledby={`${id}-title`} className={cx("mx-auto flex w-full max-w-5xl flex-col gap-10 px-5 py-16 sm:py-24", className)}>
      <header className="flex flex-col gap-3 text-center">
        <h2 id={`${id}-title`} className="text-3xl font-bold tracking-tight sm:text-4xl">
          {title}
        </h2>
        {lead && <p className="mx-auto max-w-2xl text-lg leading-relaxed text-muted">{lead}</p>}
      </header>
      {children}
    </section>
  );
}

function Hero() {
  return (
    <section className="mx-auto grid w-full max-w-5xl items-center gap-12 px-5 pt-12 pb-16 sm:pt-20 lg:grid-cols-[minmax(0,1fr)_minmax(0,28rem)]">
      <div className="flex flex-col gap-7">
        <p className={badgeClass("primary", "gap-1.5 rounded-full px-3 py-1.5 text-sm")}>
          <Sparkles aria-hidden="true" className="size-4" />
          AI 면접관이 공고를 읽고 질문합니다
        </p>
        <h1 className="text-4xl leading-tight font-bold tracking-tight sm:text-[3.4rem] sm:leading-[1.2]">
          실전처럼 연습하는
          <br />
          AI 모의면접
        </h1>
        <p className="max-w-xl text-lg leading-relaxed text-muted">
          지원할 채용 공고와 내 이력서로 맞춤 질문을 만들고, 꼬리 질문까지 이어지는 면접을 연습하세요.
        </p>
        <nav aria-label="시작하기" className="flex flex-col gap-4 sm:max-w-sm">
          <DemoLoginButton variant="primary" />
          <div className="flex items-center gap-2 text-sm text-muted">
            <span>내 계정으로 쓰려면</span>
            <Link href="/signup" className="font-semibold text-primary-700 hover:underline dark:text-primary-300">
              가입
            </Link>
            <span aria-hidden="true">또는</span>
            <Link href="/login" className="font-semibold text-primary-700 hover:underline dark:text-primary-300">
              로그인
            </Link>
          </div>
        </nav>
      </div>
      <InterviewPreview />
    </section>
  );
}

function Facts() {
  return (
    <section aria-label="면접 규칙" className="border-y border-line bg-surface">
      <dl className="mx-auto grid w-full max-w-5xl grid-cols-2 gap-y-8 px-5 py-10 sm:grid-cols-4">
        {FACTS.map((f) => (
          <div key={f.label} className="flex flex-col items-center gap-1 text-center">
            <dt className="order-2 text-sm text-muted">{f.label}</dt>
            <dd className="order-1 text-3xl font-extrabold text-primary-700 tabular-nums dark:text-primary-300">{f.value}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}

function Steps() {
  return (
    <Section id="steps" title="세 단계면 끝납니다" lead="공고만 있으면 바로 시작할 수 있습니다. 공고가 없으면 예시 공고로 둘러볼 수 있습니다.">
      {/* 실제로 순서가 있는 과정이라 번호를 붙인다 */}
      <ol className="grid gap-4 sm:grid-cols-3">
        {STEPS.map((s, i) => (
          <li key={s.title} className="card flex flex-col gap-4 p-7">
            <span className="flex items-center gap-3">
              <span aria-hidden="true" className="grid size-12 place-items-center rounded-2xl bg-primary text-white">
                <s.icon className="size-6" />
              </span>
              <span className="text-sm font-bold text-primary-700 dark:text-primary-300">{i + 1}단계</span>
            </span>
            <h3 className="text-xl font-bold">{s.title}</h3>
            <p className="leading-relaxed text-muted">{s.body}</p>
          </li>
        ))}
      </ol>
    </Section>
  );
}

function Features() {
  return (
    <Section id="features" title="실제 면접처럼, 끝까지 파고듭니다" lead="정해진 문제집이 아니라 내 공고와 내 답변에 맞춰 질문이 달라집니다.">
      <div className="flex flex-col gap-20">
        <Feature
          icon={FileText}
          title="공고와 이력서로 맞춤 질문"
          body="공고에서 요구 역량과 중요도를 뽑고, 이력서의 경험을 직접 묻는 질문과 이력서에 근거가 없는 역량을 확인하는 질문을 섞습니다."
          points={["공고마다 역량과 중요도를 따로 분석", "이력서 경험을 직접 묻는 질문", "부족한 역량을 확인하는 질문"]}
          preview={<CompetencyPreview />}
        />
        <Feature
          icon={MessageCircleMore}
          title="답변을 듣고 다시 묻는 꼬리 질문"
          body="답이 막연하거나 수치가 빠지면 AI가 그 부분을 짚어 다시 묻습니다. 질문마다 최대 2번까지 이어지고, 제한 시간은 180초입니다."
          points={["답변 내용에 맞춘 꼬리 질문", "질문을 소리로 읽어 주기, 말로 답하기", "끊겨도 마지막 질문부터 이어서"]}
          preview={<FollowUpPreview />}
          reverse
        />
        <Feature
          icon={BarChart3}
          title="역량별 점수와 고칠 점"
          body="역량별 점수와 등급, 질문별 근거와 피드백, 개선 답안 예시를 줍니다. 답변 길이, 습관어, 수치 근거, STAR 구조는 AI 없이 따로 계산합니다."
          points={["역량별 점수와 등급", "질문별 피드백과 개선 답안", "면접을 거듭할수록 보이는 점수 추이"]}
          preview={<ReportPreview />}
        />
        <Feature
          icon={ShieldCheck}
          title="개인정보는 가리고, 숨은 지시문은 막고"
          body="이름과 연락처는 가린 뒤에 AI에 보내고, 이력서 원본은 30일 뒤 지웁니다. 공고나 이력서에 숨은 지시문은 찾아서 무력화합니다."
          points={["이름, 연락처, 이메일 가리기", "이력서 원본 30일 뒤 자동 삭제", "숨은 지시문 탐지와 안내"]}
          preview={<PrivacyPreview />}
          reverse
        />
      </div>
    </Section>
  );
}

function Feature({
  icon: Icon,
  title,
  body,
  points,
  preview,
  reverse = false,
}: {
  icon: React.ComponentType<{ className?: string }>;
  title: string;
  body: string;
  points: readonly string[];
  preview: React.ReactNode;
  reverse?: boolean;
}) {
  return (
    <article className="grid items-center gap-10 lg:grid-cols-2 lg:gap-16">
      <div className={cx("flex flex-col gap-5", reverse && "lg:order-2")}>
        <span aria-hidden="true" className="grid size-12 place-items-center rounded-2xl bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300">
          <Icon className="size-6" />
        </span>
        <h3 className="text-2xl font-bold tracking-tight sm:text-[1.75rem]">{title}</h3>
        <p className="text-lg leading-relaxed text-muted">{body}</p>
        <ul className="flex flex-col gap-2.5">
          {points.map((p) => (
            <li key={p} className="flex items-center gap-2.5 font-medium">
              <span aria-hidden="true" className="grid size-5 shrink-0 place-items-center rounded-full bg-good-soft text-good dark:bg-zinc-800 dark:text-emerald-300">
                <svg viewBox="0 0 12 12" className="size-3" fill="none" stroke="currentColor" strokeWidth="2">
                  <path d="M2.5 6.5l2.2 2.2L9.5 3.8" strokeLinecap="round" strokeLinejoin="round" />
                </svg>
              </span>
              {p}
            </li>
          ))}
        </ul>
      </div>
      <div aria-hidden="true" className={cx(reverse && "lg:order-1")}>
        {preview}
      </div>
    </article>
  );
}

function Faq() {
  return (
    <Section id="faq" title="자주 묻는 질문" className="max-w-3xl">
      <div className="flex flex-col gap-3">
        {FAQ.map((f) => (
          <details key={f.q} className="card group p-0">
            <summary className="flex cursor-pointer list-none items-center justify-between gap-4 px-6 py-5 font-bold">
              {f.q}
              <ChevronDown aria-hidden="true" className="size-5 shrink-0 text-muted transition-transform group-open:rotate-180" />
            </summary>
            <p className="px-6 pb-6 leading-relaxed text-muted">{f.a}</p>
          </details>
        ))}
      </div>
    </Section>
  );
}

function FinalCta() {
  return (
    <section aria-labelledby="cta-title" className="px-5 pb-20">
      <div className="mx-auto flex w-full max-w-5xl flex-col items-center gap-6 rounded-3xl bg-primary px-6 py-14 text-center text-white sm:py-16">
        <h2 id="cta-title" className="text-3xl font-bold tracking-tight sm:text-4xl">
          다음 면접, 미리 한 번 보고 가세요
        </h2>
        <p className="max-w-xl text-lg text-white">가입 없이 데모 계정으로 바로 둘러보거나, 가입하고 무료 이용권 3개로 실제 AI 면접을 시작하세요.</p>
        <div className="flex flex-col gap-3 sm:flex-row">
          <Link href="/signup" className={buttonClass("secondary", "lg", "rounded-2xl text-primary-700 ring-0 dark:bg-white dark:text-primary-700 dark:hover:bg-primary-50")}>
            가입하고 시작하기
          </Link>
          <DemoLoginButton variant="onPrimary" label="데모 계정으로 둘러보기" />
        </div>
      </div>
    </section>
  );
}

function Footer() {
  return (
    <footer className="border-t border-line">
      <div className="mx-auto flex w-full max-w-5xl flex-col items-center justify-between gap-4 px-5 py-8 text-sm text-muted sm:flex-row">
        <p className="flex items-center gap-2 font-semibold text-zinc-700 dark:text-zinc-300">
          <Lock aria-hidden="true" className="size-4" />
          개인정보는 가려서 AI에 보냅니다
        </p>
        <ServerStatus />
      </div>
    </footer>
  );
}

/* ───────── 미리 보기 카드 (장식) ───────── */

function InterviewPreview() {
  return (
    <div aria-hidden="true" className="card flex flex-col gap-5 p-6 shadow-xl shadow-zinc-900/5">
      <div className="flex items-center justify-between">
        <div className="flex flex-col gap-2">
          <span className="text-sm font-semibold text-muted">질문 2 / 5</span>
          <span className="h-1.5 w-40 rounded-full bg-zinc-100 dark:bg-zinc-800">
            <span className="block h-full w-2/5 rounded-full bg-primary" />
          </span>
        </div>
        <span className="flex items-center gap-1.5 rounded-full bg-zinc-100 px-3 py-1.5 text-sm font-semibold tabular-nums dark:bg-zinc-800">
          <Timer className="size-4 text-primary" />
          2:14
        </span>
      </div>
      <div className="flex flex-col gap-2">
        <span className={badgeClass("primary")}>꼬리 질문</span>
        <p className="text-lg leading-snug font-bold">같은 결제 요청이 동시에 두 번 들어오면 어떻게 막으셨나요?</p>
      </div>
      <div className="self-end rounded-2xl rounded-br-md bg-primary px-4 py-3 text-sm leading-relaxed text-white">
        주문마다 멱등 키를 받고, 유니크 제약이 걸린 테이블에 먼저 기록한 뒤 결제를 진행했습니다.
      </div>
      <div className="grid grid-cols-3 gap-2 border-t border-line pt-4 text-center">
        {[
          ["답변 길이", "적정"],
          ["수치 근거", "2회"],
          ["습관어", "0회"],
        ].map(([k, v]) => (
          <div key={k} className="flex flex-col gap-0.5 rounded-xl bg-zinc-50 py-2 dark:bg-zinc-800">
            <span className="text-xs text-muted">{k}</span>
            <span className="font-bold tabular-nums">{v}</span>
          </div>
        ))}
      </div>
    </div>
  );
}

function CompetencyPreview() {
  const rows = [
    ["Kotlin, Spring Boot 기반 API 설계", 20],
    ["동시성 제어", 18],
    ["트래픽 대응 성능 개선", 16],
    ["장애 대응과 재발 방지", 14],
  ] as const;
  return (
    <div className="card flex flex-col gap-4 p-6 shadow-xl shadow-zinc-900/5">
      <div className="flex items-center justify-between">
        <span className="font-bold">요구 역량 7개</span>
        <span className={badgeClass("good")}>분석 완료</span>
      </div>
      <ul className="flex flex-col gap-3">
        {rows.map(([name, w]) => (
          <li key={name} className="flex flex-col gap-1.5">
            <span className="flex justify-between text-sm">
              <span className="font-medium">{name}</span>
              <span className="text-muted tabular-nums">중요도 {w}</span>
            </span>
            <span className="h-2 rounded-full bg-zinc-100 dark:bg-zinc-800">
              <span className="block h-full rounded-full bg-primary" style={{ width: `${w * 4.5}%` }} />
            </span>
          </li>
        ))}
      </ul>
      <p className="flex gap-2 rounded-xl bg-zinc-50 p-3 text-sm dark:bg-zinc-800">
        <span className={badgeClass("neutral")}>이력서 경험</span>
        <span className="text-muted">점심마다 2초를 넘던 응답 시간은 어떻게 줄이셨나요?</span>
      </p>
    </div>
  );
}

function FollowUpPreview() {
  return (
    <div className="card flex flex-col gap-3 p-6 shadow-xl shadow-zinc-900/5">
      <p className="max-w-[85%] rounded-2xl rounded-tl-md bg-zinc-100 px-4 py-3 text-sm leading-relaxed dark:bg-zinc-800">
        평균 응답 시간을 40% 줄이셨다고 했는데, 어떤 지표로 병목을 찾으셨나요?
      </p>
      <p className="max-w-[85%] self-end rounded-2xl rounded-br-md bg-primary px-4 py-3 text-sm leading-relaxed text-white">APM으로 보니 주문 목록 조회에서 N+1 쿼리가 나오고 있었습니다.</p>
      <div className="flex items-center gap-2 pt-1">
        <span className={badgeClass("primary")}>꼬리 질문 1</span>
        <span className="h-px flex-1 bg-line" />
      </div>
      <p className="max-w-[85%] rounded-2xl rounded-tl-md bg-zinc-100 px-4 py-3 text-sm leading-relaxed dark:bg-zinc-800">
        피크 시간대 p95 지연 시간은 개선 전후로 각각 얼마였나요?
      </p>
      <p className="flex items-center gap-1.5 self-end text-xs font-semibold text-muted">
        <Timer className="size-3.5" />
        남은 시간 2:41
      </p>
    </div>
  );
}

function ReportPreview() {
  const rows = [
    ["동시성 제어", 4.0],
    ["트래픽 대응 성능 개선", 3.5],
    ["장애 대응과 재발 방지", 3.0],
  ] as const;
  return (
    <div className="card flex flex-col gap-5 p-6 shadow-xl shadow-zinc-900/5">
      <div className="flex items-center gap-4">
        <span className="grid size-16 place-items-center rounded-full bg-primary text-3xl font-extrabold text-white">A</span>
        <span className="text-muted">
          총점 <span className="text-2xl font-extrabold text-zinc-900 tabular-nums dark:text-zinc-100">82.40</span> / 100
        </span>
      </div>
      <ul className="flex flex-col gap-3">
        {rows.map(([name, score]) => (
          <li key={name} className="flex flex-col gap-1.5">
            <span className="flex justify-between text-sm">
              <span className="font-medium">{name}</span>
              <span className="font-bold text-primary-700 tabular-nums dark:text-primary-300">{score.toFixed(2)} / 5</span>
            </span>
            <span className="h-2 rounded-full bg-zinc-100 dark:bg-zinc-800">
              <span className="block h-full rounded-full bg-primary" style={{ width: `${score * 20}%` }} />
            </span>
          </li>
        ))}
      </ul>
      <p className="rounded-xl bg-primary-soft p-3 text-sm leading-relaxed dark:bg-primary-950">
        <span className="font-bold text-primary-700 dark:text-primary-300">피드백</span> 개선 전후 수치와 본인이 맡은 부분을 함께 말하면 설득력이 높아집니다.
      </p>
    </div>
  );
}

function PrivacyPreview() {
  return (
    <div className="card flex flex-col gap-4 p-6 font-mono text-sm shadow-xl shadow-zinc-900/5">
      <div className="flex flex-col gap-1.5 rounded-xl bg-zinc-50 p-4 font-sans dark:bg-zinc-800">
        <span className="text-xs font-bold text-muted">올린 이력서</span>
        <span>한도윤, 010-0000-0000</span>
        <span>sample.candidate@example.com</span>
      </div>
      <div className="flex items-center justify-center gap-2 font-sans text-xs font-semibold text-muted">
        <Lock className="size-3.5" />
        AI에 보내기 전에 가립니다
      </div>
      <div className="flex flex-col gap-1.5 rounded-xl bg-primary-soft p-4 font-sans dark:bg-primary-950">
        <span className="text-xs font-bold text-primary-700 dark:text-primary-300">AI가 받는 내용</span>
        <span>[이름], [전화번호]</span>
        <span>[이메일]</span>
      </div>
      <p className="flex items-start gap-2 rounded-xl bg-caution-soft p-3 font-sans text-xs leading-relaxed text-caution dark:bg-zinc-800 dark:text-amber-300">
        <ShieldCheck className="size-4 shrink-0" />
        공고 속 숨은 지시문 1개를 찾아 무력화했습니다
      </p>
    </div>
  );
}
