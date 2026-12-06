import { BarChart3, FileText, MessageCircleMore, ShieldCheck, Sparkles, Timer } from "lucide-react";
import Link from "next/link";
import { DemoLoginButton } from "@/features/auth/DemoLoginButton";
import { ServerStatus } from "@/features/system/ServerStatus";

const FEATURES = [
  { icon: FileText, title: "공고와 이력서로 맞춤 질문", body: "공고에서 요구 역량을 뽑고, 이력서 경험과 부족한 역량을 함께 묻습니다." },
  { icon: MessageCircleMore, title: "꼬리 질문과 제한 시간", body: "답변을 바탕으로 꼬리 질문이 최대 2번 이어지고, 질문마다 180초가 주어집니다." },
  { icon: BarChart3, title: "역량별 점수와 답변 분석", body: "역량별 점수, 등급, 질문별 피드백과 습관어, STAR 구조, 수치 근거를 보여 줍니다." },
  { icon: ShieldCheck, title: "개인정보 보호", body: "연락처와 이름은 가려서 AI에 보내고, 숨은 지시문은 찾아 무력화합니다." },
] as const;

export default function Home() {
  return (
    <main className="mx-auto flex w-full max-w-6xl flex-1 flex-col gap-16 px-5 py-12 sm:py-20">
      <section className="grid items-center gap-12 lg:grid-cols-[minmax(0,1fr)_minmax(0,28rem)]">
        <div className="flex flex-col gap-7">
          <p className="flex w-fit items-center gap-1.5 rounded-full bg-primary-soft px-3 py-1.5 text-sm font-semibold text-primary dark:bg-emerald-950 dark:text-emerald-300">
            <Sparkles aria-hidden="true" className="size-4" />
            AI 면접관이 공고를 읽고 질문합니다
          </p>
          <h1 className="text-4xl leading-tight font-bold tracking-tight sm:text-[3.4rem] sm:leading-[1.2]">
            실전처럼 연습하는
            <br />
            AI 모의면접
          </h1>
          <p className="max-w-xl text-lg leading-relaxed text-zinc-600 dark:text-zinc-400">
            지원할 채용 공고와 내 이력서로 맞춤 질문을 만들고, 꼬리 질문까지 이어지는 면접을 연습하세요.
          </p>
          <nav aria-label="시작하기" className="flex flex-col gap-4 sm:max-w-sm">
            <DemoLoginButton variant="primary" />
            <div className="flex items-center gap-2 text-sm text-zinc-600 dark:text-zinc-400">
              <span>내 계정으로 쓰려면</span>
              <Link href="/signup" className="font-semibold text-primary hover:underline">
                가입
              </Link>
              <span aria-hidden="true">또는</span>
              <Link href="/login" className="font-semibold text-primary hover:underline">
                로그인
              </Link>
            </div>
          </nav>
        </div>
        <InterviewPreview />
      </section>

      <ul aria-label="주요 기능" className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {FEATURES.map((f) => (
          <li key={f.title} className="card flex flex-col gap-3 p-6">
            <span aria-hidden="true" className="grid size-11 place-items-center rounded-xl bg-primary-soft text-primary dark:bg-emerald-950 dark:text-emerald-300">
              <f.icon className="size-5" />
            </span>
            <p className="text-[1.05rem] font-bold">{f.title}</p>
            <p className="text-sm leading-relaxed text-zinc-600 dark:text-zinc-400">{f.body}</p>
          </li>
        ))}
      </ul>

      <ServerStatus />
    </main>
  );
}

/** 면접 화면을 줄여 보여 주는 장식용 카드. 실제 화면과 같은 요소(진행, 타이머, 질문, 답변, 점수)를 담는다 */
function InterviewPreview() {
  return (
    <div aria-hidden="true" className="card flex flex-col gap-5 p-6 shadow-xl shadow-zinc-900/5">
      <div className="flex items-center justify-between">
        <div className="flex flex-col gap-2">
          <span className="text-sm font-semibold text-zinc-500">질문 2 / 5</span>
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
        <span className="w-fit rounded-md bg-caution-soft px-2 py-0.5 text-xs font-semibold text-caution">꼬리 질문</span>
        <p className="text-lg leading-snug font-bold">같은 결제 요청이 동시에 두 번 들어오면 어떻게 막으셨나요?</p>
      </div>
      <div className="self-end rounded-2xl rounded-br-md bg-primary px-4 py-3 text-sm leading-relaxed text-white">
        주문마다 멱등 키를 받고, 유니크 제약이 걸린 테이블에 먼저 기록한 뒤 결제를 진행했습니다.
      </div>
      <div className="grid grid-cols-3 gap-2 border-t border-zinc-100 pt-4 text-center dark:border-zinc-800">
        {[
          ["구체성", "4.0"],
          ["수치 근거", "3.5"],
          ["STAR", "3/4"],
        ].map(([k, v]) => (
          <div key={k} className="flex flex-col gap-0.5 rounded-xl bg-zinc-50 py-2 dark:bg-zinc-800">
            <span className="text-xs text-zinc-500">{k}</span>
            <span className="font-bold tabular-nums">{v}</span>
          </div>
        ))}
      </div>
    </div>
  );
}
