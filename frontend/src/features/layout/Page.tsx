import { cx } from "@/lib/ui";
import { BackLink } from "./BackLink";

/**
 * 로그인 뒤 화면의 공통 폭. 좌우 여백 없이 화면 끝까지 쓰고, 아주 넓은 모니터(1800px 넘음)에서만 글 줄이
 * 너무 길어지지 않게 상한을 둔다. 머리말(AppHeader)도 같은 폭과 안쪽 여백을 쓴다.
 */
export const PAGE_FRAME = "mx-auto w-full max-w-[112rem] px-4 sm:px-6 lg:px-10";

/** 화면 본문. [className]에는 간격이나 배치만 더한다 */
export function Page({ children, className, label }: { children: React.ReactNode; className?: string; label?: string }) {
  return (
    <main aria-label={label} className={cx(PAGE_FRAME, "flex flex-1 flex-col gap-6 py-6 lg:py-8", className)}>
      {children}
    </main>
  );
}

/**
 * 화면 머리: 뒤로 가기, 제목, 설명을 왼쪽에, 주요 동작을 오른쪽에 둔다. 좁은 화면에서는 동작이 아래로 내려간다.
 * [meta]는 제목 아래의 상태 배지 같은 짧은 정보다.
 */
export function PageHeader({
  title,
  back,
  description,
  meta,
  actions,
}: {
  title: React.ReactNode;
  back?: { href: string; label: string };
  description?: React.ReactNode;
  meta?: React.ReactNode;
  actions?: React.ReactNode;
}) {
  return (
    <header className="flex flex-col gap-4 border-b border-line pb-5 md:flex-row md:items-end md:justify-between">
      <div className="flex min-w-0 flex-col gap-1.5">
        {back && <BackLink href={back.href}>{back.label}</BackLink>}
        <h1 className="text-2xl font-bold tracking-tight lg:text-[1.75rem]">{title}</h1>
        {description && <p className="max-w-3xl text-sm leading-relaxed text-muted">{description}</p>}
        {meta && <div className="mt-1 flex flex-wrap items-center gap-2 text-sm text-muted">{meta}</div>}
      </div>
      {actions && <div className="flex shrink-0 flex-wrap items-center gap-2">{actions}</div>}
    </header>
  );
}

/**
 * 넓은 화면에서 본문과 옆 칸을 나란히 둔다. 좁은 화면에서는 위아래로 쌓인다(옆 칸이 아래).
 * [sticky]면 옆 칸이 스크롤해도 머리말 아래에 붙어 있다(옆 칸이 화면보다 짧을 때만 쓴다).
 */
export function SplitLayout({
  children,
  aside,
  asideLabel,
  wideAside = false,
  sticky = false,
}: {
  children: React.ReactNode;
  aside: React.ReactNode;
  asideLabel?: string;
  wideAside?: boolean;
  sticky?: boolean;
}) {
  return (
    <div
      className={cx(
        "grid items-start gap-6",
        wideAside ? "xl:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]" : "lg:grid-cols-[minmax(0,1fr)_20rem] xl:grid-cols-[minmax(0,1fr)_24rem]",
      )}
    >
      <div className="flex min-w-0 flex-col gap-6">{children}</div>
      <aside
        aria-label={asideLabel}
        className={cx("flex min-w-0 flex-col gap-6", sticky && (wideAside ? "xl:sticky xl:top-20" : "lg:sticky lg:top-20"))}
      >
        {aside}
      </aside>
    </div>
  );
}

/**
 * 옆 칸의 안내 카드: 이 화면에서 일어나는 일을 순서대로 짧게 알린다.
 * [items]의 순서가 화면에 번호로 보인다.
 */
export function GuideCard({ title, items, children }: { title: string; items: Array<{ title: string; body: React.ReactNode }>; children?: React.ReactNode }) {
  const id = `guide-${title.replace(/\s+/g, "-")}`;
  return (
    <section aria-labelledby={id} className="card flex flex-col gap-4 p-5">
      <h2 id={id} className="text-base font-bold">
        {title}
      </h2>
      <ol className="flex flex-col gap-4">
        {items.map((item, i) => (
          <li key={item.title} className="flex gap-3">
            <span aria-hidden="true" className="grid size-7 shrink-0 place-items-center rounded-full bg-primary-soft text-sm font-bold text-primary-700 dark:bg-primary-950 dark:text-primary-300">
              {i + 1}
            </span>
            <span className="flex flex-col gap-0.5">
              <span className="text-sm font-semibold">{item.title}</span>
              <span className="text-sm leading-relaxed text-muted">{item.body}</span>
            </span>
          </li>
        ))}
      </ol>
      {children}
    </section>
  );
}
