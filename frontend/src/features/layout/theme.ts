/**
 * 화면 테마. html의 data-theme 속성이 "light" 또는 "dark"면 그 테마를, 없으면 운영체제 설정을 따른다.
 * 고른 값은 localStorage에 기억한다(로그인과 무관한 화면 취향이라 서버에 보내지 않는다).
 */
export type Theme = "light" | "dark";

export const THEME_STORAGE_KEY = "theme";

/**
 * 첫 화면을 그리기 전에 head에서 도는 스크립트. 저장한 값이 있으면 html에 붙여 깜빡임을 막는다.
 * 저장소를 쓸 수 없으면(사생활 보호 창 등) 조용히 운영체제 설정을 따른다.
 */
export const THEME_INIT_SCRIPT = `(function(){try{var t=localStorage.getItem("${THEME_STORAGE_KEY}");if(t==="light"||t==="dark")document.documentElement.setAttribute("data-theme",t)}catch(e){}})()`;

export function readStoredTheme(): Theme | null {
  try {
    const value = localStorage.getItem(THEME_STORAGE_KEY);
    return value === "light" || value === "dark" ? value : null;
  } catch {
    return null;
  }
}

export function systemTheme(): Theme {
  return typeof window !== "undefined" && window.matchMedia?.("(prefers-color-scheme: dark)").matches ? "dark" : "light";
}

const THEME_EVENT = "themechange";

/** 지금 화면의 테마: html 속성, 저장한 값, 운영체제 설정 순서로 정한다 */
export function currentTheme(): Theme {
  const attr = document.documentElement.getAttribute("data-theme");
  if (attr === "light" || attr === "dark") return attr;
  return readStoredTheme() ?? systemTheme();
}

/** 테마가 바뀌면(버튼, 운영체제 설정) 알린다. useSyncExternalStore에 넘긴다 */
export function subscribeTheme(onChange: () => void): () => void {
  const media = window.matchMedia?.("(prefers-color-scheme: dark)");
  window.addEventListener(THEME_EVENT, onChange);
  media?.addEventListener?.("change", onChange);
  return () => {
    window.removeEventListener(THEME_EVENT, onChange);
    media?.removeEventListener?.("change", onChange);
  };
}

/** 화면에 테마를 적용하고 기억한다. 저장에 실패해도 화면은 바뀐다 */
export function applyTheme(theme: Theme, remember = true) {
  document.documentElement.setAttribute("data-theme", theme);
  window.dispatchEvent(new Event(THEME_EVENT));
  if (!remember) return;
  try {
    localStorage.setItem(THEME_STORAGE_KEY, theme);
  } catch {
    // 저장소를 쓸 수 없으면 이번 방문 동안만 유지된다
  }
}
