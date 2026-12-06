import Link from "next/link";
import { DemoLoginButton } from "@/features/auth/DemoLoginButton";
import { ServerStatus } from "@/features/system/ServerStatus";

const FEATURES = [
  { title: "공고와 이력서로 맞춤 질문", body: "공고에서 요구 역량을 뽑고, 이력서 경험과 부족한 역량을 함께 묻습니다." },
  { title: "꼬리 질문과 제한 시간", body: "답변을 바탕으로 꼬리 질문이 최대 2번 이어지고, 질문마다 180초가 주어집니다." },
  { title: "역량별 점수와 답변 분석", body: "역량별 점수, 등급, 질문별 피드백과 습관어, STAR 구조, 수치 근거를 보여 줍니다." },
  { title: "개인정보 보호", body: "연락처와 이름은 가려서 AI에 보내고, 숨은 지시문은 찾아 무력화합니다." },
] as const;

/**
 * 첫 화면. 면접 화면과 같은 두 자리 구도다. 왼쪽 면접관 자리에는 실제로 받게 될 꼬리 질문 한 장면을,
 * 오른쪽 지원자 자리에는 서비스 설명과 시작 버튼을 둔다.
 */
export default function Home() {
  return (
    <main className="grid flex-1 lg:grid-cols-[minmax(0,1.15fr)_minmax(0,1fr)]">
      <section aria-label="면접 장면" className="seat flex flex-col justify-between gap-12 px-5 py-12 sm:px-10 lg:px-16 lg:py-20">
        <p className="text-sm text-seat-muted">
          <span className="font-semibold text-seat-ink tabular-nums">질문 2 / 5</span>
          <span className="ml-3 rounded-full border border-seat-line px-2.5 py-0.5">꼬리 질문 1</span>
          <span className="ml-3">동시성 제어</span>
        </p>
        <figure className="flex flex-col gap-8">
          <blockquote className="interviewer text-[2rem] text-seat-ink sm:text-[2.9rem] sm:leading-[1.42]">
            결제 중복을 멱등 키로 막으셨다고 했는데, 같은 키로 요청이 동시에 들어오면 어떻게 처리하셨나요?
          </blockquote>
          <div className="flex max-w-lg flex-col gap-2">
            <div className="time-bar seat-time-bar home-time-bar" aria-hidden="true">
              <span />
            </div>
            <figcaption className="text-sm text-seat-muted">방금 한 답변에서 이어진 질문입니다. 남은 시간 2:14</figcaption>
          </div>
        </figure>
        <p className="max-w-md text-sm leading-relaxed text-seat-muted">
          공고와 이력서를 읽은 AI가 질문하고, 답변을 듣고 한 번 더 파고듭니다.
        </p>
      </section>

      <section aria-label="시작" className="flex flex-col justify-center gap-10 px-5 py-12 sm:px-10 lg:px-16 lg:py-20">
        <header className="flex flex-col gap-4">
          <h1 className="font-serif text-4xl font-bold tracking-tight sm:text-5xl">AI 모의면접</h1>
          <p className="max-w-md text-lg leading-relaxed text-zinc-700 dark:text-zinc-300">
            지원할 채용 공고와 내 이력서로 맞춤 질문을 만들고, 꼬리 질문까지 이어지는 면접을 연습하세요.
          </p>
        </header>
        <nav aria-label="시작하기" className="flex max-w-sm flex-col gap-3">
          <DemoLoginButton variant="primary" />
          <div className="flex gap-4 text-sm">
            <Link href="/login" className="font-semibold underline underline-offset-4">
              로그인
            </Link>
            <Link href="/signup" className="font-semibold underline underline-offset-4">
              가입
            </Link>
          </div>
        </nav>
        <ul aria-label="주요 기능" className="flex max-w-md flex-col divide-y divide-zinc-200 border-y border-zinc-200 text-sm dark:divide-zinc-800 dark:border-zinc-800">
          {FEATURES.map((f) => (
            <li key={f.title} className="flex flex-col gap-1 py-3">
              <p className="font-semibold">{f.title}</p>
              <p className="leading-relaxed text-zinc-600 dark:text-zinc-400">{f.body}</p>
            </li>
          ))}
        </ul>
        <ServerStatus />
      </section>
    </main>
  );
}
