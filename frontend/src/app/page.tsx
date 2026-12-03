import { ServerStatus } from "@/features/system/ServerStatus";

export default function Home() {
  return (
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-8 px-4 py-16">
      <header className="flex flex-col gap-3">
        <h1 className="text-3xl font-bold tracking-tight">AI 모의면접</h1>
        <p className="text-base text-zinc-600 dark:text-zinc-400">
          지원할 채용 공고와 내 이력서로 맞춤 질문을 만들고, 꼬리 질문까지 이어지는 면접을 연습하세요.
        </p>
      </header>
      <ServerStatus />
    </main>
  );
}
