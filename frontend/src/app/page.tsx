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
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-8 px-4 py-16">
      <header className="flex flex-col gap-3">
        <h1 className="text-3xl font-bold tracking-tight">AI 모의면접</h1>
        <p className="text-base text-zinc-600 dark:text-zinc-400">
          지원할 채용 공고와 내 이력서로 맞춤 질문을 만들고, 꼬리 질문까지 이어지는 면접을 연습하세요.
        </p>
      </header>
      <ul aria-label="주요 기능" className="grid gap-3 text-sm sm:grid-cols-2">
        {FEATURES.map((f) => (
          <li key={f.title} className="rounded-xl border border-zinc-200 p-4 dark:border-zinc-800">
            <p className="font-semibold">{f.title}</p>
            <p className="mt-1 text-zinc-600 dark:text-zinc-400">{f.body}</p>
          </li>
        ))}
      </ul>
      <nav aria-label="시작하기" className="flex flex-col gap-3 sm:max-w-sm">
        <DemoLoginButton />
        <div className="flex gap-3 text-sm">
          <Link href="/login" className="font-semibold underline">
            로그인
          </Link>
          <Link href="/signup" className="font-semibold underline">
            가입
          </Link>
        </div>
      </nav>
      <ServerStatus />
    </main>
  );
}
