/**
 * 서버가 돌려주는 인젝션 경고 (REQ-INJ-02). 백엔드 `InjectionWarning`의 `blockedCount`와 같다.
 * 원문은 오지 않는다.
 */
export type InjectionWarningData = {
  /** 무력화한 문장 수. 0이면 경고를 띄우지 않는다 */
  blockedCount: number;
};

type Props = {
  /** 경고가 나온 입력의 이름. 예: "공고", "이력서" */
  source: string;
  warning?: InjectionWarningData | null;
};

/**
 * 공고, 이력서 화면에서 쓰는 인젝션 경고 (REQ-INJ-02, 시나리오 S4).
 * 지시문처럼 보이는 문장을 AI 분석에서 뺐다는 사실만 알리고, 저장이나 진행은 막지 않는다.
 *
 * 사용 예: `<InjectionWarning source="이력서" warning={response.injectionWarning} />`
 */
export function InjectionWarning({ source, warning }: Props) {
  const count = warning?.blockedCount ?? 0;
  if (!Number.isFinite(count) || count <= 0) return null;

  return (
    <div
      role="status"
      aria-label="인젝션 경고"
      className="rounded-lg border border-amber-300 bg-amber-50 p-3 text-sm text-amber-900 dark:border-amber-800 dark:bg-amber-950 dark:text-amber-200"
    >
      <p className="font-semibold">AI에게 내리는 지시처럼 보이는 문장을 찾았습니다</p>
      <p className="mt-1">
        {source}에서 {count}개 문장을 AI 분석에서 제외했습니다. 질문 생성과 채점은 나머지 내용으로 정상 진행됩니다.
      </p>
    </div>
  );
}
