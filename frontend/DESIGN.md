# 화면 디자인 규칙

화면을 새로 만들거나 고칠 때 이 규칙을 따른다. AI 에이전트도 같다. 막연히 "세련되게"를 바라면 흔한 모양(보라 그라데이션, 크림색 바탕, 지어낸 수치)으로 흘러가므로, 쓸 값과 부품을 정해 두고 화면을 캡처해 확인한다(ADR-018).

디자인 시스템은 당근의 SEED Design(Apache-2.0)이다. 토큰과 부품을 쓰되 당근의 브랜드 색(주황), 로고, 이름은 쓰지 않는다. 당근 서비스로 보이게 하지 않는다. 라이선스와 고지는 `src/seed-design/LICENSE`, `src/seed-design/NOTICE`에 있다.

## 1. 값 (토큰)

색, 크기, 간격은 이름 붙은 값만 쓴다. 16진수 색이나 `red-600` 같은 Tailwind 기본 색을 화면 코드에 직접 쓰지 않는다.

| 쓰임 | 쓸 이름 | 실제 값 |
|------|---------|---------|
| 바탕, 카드 | `bg-page`, `bg-surface`, `.card` | SEED `bg-layer-basement`, `bg-layer-default` |
| 글자, 보조 글자, 구분선 | `text-[color:var(--text)]`(기본), `text-muted`, `border-line` | SEED `fg-neutral`, `fg-neutral-muted`, `stroke-neutral-muted` |
| 강조(브랜드) | `bg-primary`, `text-primary-700`, `bg-primary-soft` | SEED 브랜드 토큰을 파랑 팔레트로 바꾼 값(`globals.css`) |
| 진행 중, 안내 | `text-info`, `bg-info-soft` | SEED `informative` |
| 끝남, 성공 | `text-good`, `bg-good-soft` | SEED `positive` |
| 주의, 약점, 시간 경고 | `text-caution`, `bg-caution-soft` | SEED `warning` (노랑) |
| 실패, 오류, 삭제 | `text-danger`, `bg-danger-soft`, `bg-danger-solid` | SEED `critical` |

- 글자에는 상태색의 `*-contrast` 토큰이 들어가 있어 연한 바탕에서도 4.5:1을 넘긴다. 새 색을 만들 때도 4.5:1을 확인한다.
- 다크 모드 값은 SEED가 바꾼다. 위 이름을 쓰면 `dark:` 보정을 붙이지 않는다. `zinc`는 아직 옮기지 않은 화면을 위한 고정 회색이라 새 화면에는 쓰지 않는다.
- SEED 토큰을 Tailwind 이름으로 바로 써도 된다(`bg-bg-brand-solid`, `text-fg-neutral-muted`, `rounded-r3`, `p-x4`).
- 글꼴은 Pretendard 하나다(`app/fonts`의 부분 글꼴). 굵기로 위계를 만들고 기울임체로 강조하지 않는다.

## 2. 부품

새로 그리지 말고 있는 부품을 쓴다.

| 부품 | 쓰는 곳 |
|------|---------|
| `buttonClass(variant, size)` (`lib/ui.ts`) | 모든 버튼과 버튼 모양 링크. SEED ActionButton 모양이다. `primary`(파랑)는 한 화면의 주요 동작 하나에만 쓴다 |
| `badgeClass(tone)` (`lib/ui.ts`), `StatusBadge` | 상태 표시. SEED Badge(연한 바탕) |
| `Notice` (`features/layout/Notice.tsx`) | 화면 안 안내 상자. SEED Callout. 뜻에 맞는 tone(info, warning, critical, positive)을 고른다 |
| `Page`, `PageHeader`, `SplitLayout`, `GuideCard` (`features/layout/Page.tsx`) | 로그인 뒤 화면의 틀. 좌우 여백 없이 넓게 쓰고 넓은 화면에서는 본문과 옆 칸을 나란히 둔다 |
| `src/seed-design/ui/*` | SEED CLI가 복사한 부품 원본. 고치지 않는다. 더 필요하면 `npx @seed-design/cli@1.7.4 add ui:<이름>`으로 받는다 |

SEED 부품의 CSS는 CSS 층 밖에서 불러온다. 층에 넣으면 화면마다 CSS를 불러오는 순서에 따라 층 순서가 달라져, Tailwind의 버튼 초기화가 SEED 버튼 모양을 지우는 화면이 생겼다(개발 기록 사례 32). 그래서 부품의 여백과 색은 Tailwind 유틸리티로 바뀌지 않는다. 부품에는 배치(self-start, flex-1, 너비)만 붙이고, 꼭 바꿔야 하면 `text-danger!`처럼 !를 붙인다.

## 3. 금지

- 크림색, 베이지 바탕과 초록 버튼, 보라나 남색 그라데이션, 유리 효과(흐린 반투명 카드)
- 제목이나 강조의 기울임체, 큰 따옴표 장식
- 지어낸 수치와 후기: "이용자 12,000명", 별점, 후기 개수, 가짜 고객사 로고. 화면에 쓰는 숫자는 정책 값(이용권 3개, 180초 등)이나 실제 데이터만
- 진행 중 표시에 경고색(노랑, 주황) 쓰기. 진행 중은 info(파랑)다
- 한 화면에 파란 주요 버튼 여러 개
- 장식용 이모지, 영어 자리표시 문구("Lorem ipsum", "Get started")
- 당근의 주황 브랜드 색, 로고, "당근" 이름

## 4. 문구

저장소 문구 규칙(루트 `AGENTS.md`)을 따른다. 가운뎃점, 긴 대시, 화살표, 이모지를 쓰지 않는다. 화면 문구는 존댓말 평서문으로 짧게 쓰고, 버튼은 무엇이 일어나는지를 동사로 쓴다("공고 읽고 역량 분석", "다시 분석"). 오류는 무엇이 잘못됐는지와 무엇을 하면 되는지를 함께 쓴다.

## 5. 사진과 그림

사진과 사람 얼굴을 쓰지 않는다. 그림은 lucide 아이콘과 실제 화면(예: 랜딩의 면접 미리보기)만 쓴다. 예시 데이터는 가상의 회사와 인물로 만들고 그렇다고 밝힌다(`public/samples`).

## 6. 최종 확인

"다 됐다"는 보고를 믿지 말고 화면을 캡처해 본다. 에이전트는 화면을 스스로 보지 못한다.

1. `scripts/verify.sh`와 E2E가 통과한다.
2. 바꾼 화면을 1440px, 1920px, 390px 너비에서 밝은 모드와 다크 모드로 캡처한다(`KEEP_UP=1 scripts/e2e.sh` 후 Playwright 스크린숏).
3. 위 금지 항목, 가로 스크롤, 글자 겹침, 빈 로딩 화면, 4.5:1 미만 글자를 찾아 고친다.
4. 남은 문제는 "제목이 두 줄로 잘린다, 문구를 줄인다"처럼 구체적으로 적고 고친다.
