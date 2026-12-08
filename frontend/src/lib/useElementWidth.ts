import { useEffect, useRef, useState } from "react";

/**
 * 요소의 실제 너비(px)를 따라간다. SVG 차트가 넓은 화면에서 비율대로 커지지 않고, 높이는 그대로 둔 채 가로로만 늘어나게 할 때 쓴다.
 * ResizeObserver가 없는 환경(jsdom)에서는 [initial]을 쓴다.
 */
export function useElementWidth(initial = 720, min = 280) {
  const ref = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(initial);
  useEffect(() => {
    const el = ref.current;
    if (!el || typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(([entry]) => setWidth(Math.max(min, Math.round(entry.contentRect.width))));
    observer.observe(el);
    return () => observer.disconnect();
  }, [min]);
  return { ref, width };
}
