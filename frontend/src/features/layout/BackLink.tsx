import { ChevronLeft } from "lucide-react";
import Link from "next/link";

/** 제목 위 왼쪽의 뒤로 가기 링크. 모든 화면에서 같은 자리와 모양을 쓴다 */
export function BackLink({ href, children }: { href: string; children: React.ReactNode }) {
  return (
    <Link href={href} className="flex w-fit items-center gap-0.5 text-sm font-medium text-muted hover:text-zinc-900 dark:hover:text-zinc-100">
      <ChevronLeft aria-hidden="true" className="size-4" />
      {children}
    </Link>
  );
}
