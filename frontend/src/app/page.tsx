import Link from "next/link";
import { DemoLoginButton } from "@/features/auth/DemoLoginButton";
import { ServerStatus } from "@/features/system/ServerStatus";

const FEATURES = [
  { title: "공고와 이력서로 맞춤 질문", body: "공고에서 요구 역량을 뽑고, 이력서 경험과 부족한 역량을 함께 묻습니다." },
  { title: "꼬리 질문과 제한 시간", body: "답변을 바탕으로 꼬리 질문이 최대 2번 이어지고, 질문마다 180초가 주어집니다." },
  { title: "역량별 점수와 답변 분석", body: "역량별 점수, 등급, 질문별 피드백과 습관어, STAR 구조, 수치 근거를 보여 줍니다." },
  { title: "개인정보 보호", body: "연락처와 이름은 가려서 AI에 보내고, 숨은 지시문은 찾아 무력화합니다." },
] as const;

export default function Home() {
  return (
    <main className="mx-auto flex w-full max-w-4xl flex-1 flex-col gap-12 px-4 py-14 sm:py-20">
      <header className="flex flex-col gap-8">
        <h1 className="text-base font-semibold text-zinc-600 dark:text-zinc-400">AI 모의면접</h1>
        {/* 첫 화면은 실제 면접에서 받게 될 꼬리 질문 한 장면으로 시작한다 */}
        <figure className="flex max-w-3xl flex-col gap-4">
          <blockquote className="interviewer text-3xl text-ink sm:text-[2.6rem] sm:leading-[1.45]">
            결제 중복을 멱등 키로 막으셨다고 했는데, 같은 키로 요청이 동시에 들어오면 어떻게 처리하셨나요?
          </blockquote>
          <div className="time-bar home-time-bar max-w-md" aria-hidden="true">
            <span />
          </div>
          <figcaption className="text-sm text-zinc-500">꼬리 질문 1, 방금 한 답변에서 이어진 질문입니다. 남은 시간 2:14</figcaption>
        </figure>
        <p className="max-w-2xl text-lg leading-relaxed text-zinc-700 dark:text-zinc-300">
          지원할 채용 공고와 내 이력서로 맞춤 질문을 만들고, 꼬리 질문까지 이어지는 면접을 연습하세요.
        </p>
        <nav aria-label="시작하기" className="flex flex-col gap-3 sm:max-w-xs">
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
      </header>
      <ul aria-label="주요 기능" className="grid gap-x-10 gap-y-6 border-t border-zinc-300 pt-8 text-sm sm:grid-cols-2 dark:border-zinc-700">
        {FEATURES.map((f) => (
          <li key={f.title} className="flex flex-col gap-1">
            <p className="font-semibold">{f.title}</p>
            <p className="leading-relaxed text-zinc-600 dark:text-zinc-400">{f.body}</p>
          </li>
        ))}
      </ul>
      <ServerStatus />
    </main>
  );
}
