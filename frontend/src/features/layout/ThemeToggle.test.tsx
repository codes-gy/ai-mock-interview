import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { THEME_INIT_SCRIPT, THEME_STORAGE_KEY } from "./theme";
import { ThemeToggle } from "./ThemeToggle";

/** 운영체제 설정(prefers-color-scheme)을 흉내 낸다 */
function mockSystemDark(dark: boolean) {
  vi.stubGlobal(
    "matchMedia",
    vi.fn((query: string) => ({
      matches: query === "(prefers-color-scheme: dark)" ? dark : false,
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })),
  );
}

const root = () => document.documentElement;

beforeEach(() => {
  localStorage.clear();
  root().removeAttribute("data-theme");
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("다크 모드 전환", () => {
  it("[TECH] 고른 적이 없으면 운영체제 설정을 따르고, 누르면 반대 테마로 바꿔 기억한다", async () => {
    mockSystemDark(true);
    render(<ThemeToggle />);

    const button = await screen.findByRole("button", { name: "라이트 모드로 전환" });
    expect(root()).not.toHaveAttribute("data-theme");

    await userEvent.click(button);

    expect(root()).toHaveAttribute("data-theme", "light");
    expect(root()).toHaveAttribute("data-seed-user-color-scheme", "light"); // SEED 색 토큰도 같은 테마를 쓴다
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe("light");
    expect(screen.getByRole("button", { name: "다크 모드로 전환" })).toBeInTheDocument();
  });

  it("[TECH] 저장해 둔 테마가 있으면 운영체제 설정보다 우선한다", async () => {
    mockSystemDark(false);
    localStorage.setItem(THEME_STORAGE_KEY, "dark");
    render(<ThemeToggle />);

    expect(await screen.findByRole("button", { name: "라이트 모드로 전환" })).toBeInTheDocument();
    expect(root()).toHaveAttribute("data-theme", "dark");
  });

  it("[TECH] 저장소를 쓸 수 없어도 화면 테마는 바뀐다", async () => {
    mockSystemDark(false);
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new Error("저장소 막힘");
    });
    render(<ThemeToggle />);

    await userEvent.click(await screen.findByRole("button", { name: "다크 모드로 전환" }));

    expect(root()).toHaveAttribute("data-theme", "dark");
    vi.restoreAllMocks();
  });

  it("[TECH] 첫 화면을 그리기 전에 도는 스크립트는 저장한 값만 html에 붙이고, 이상한 값은 무시한다", () => {
    mockSystemDark(false);
    localStorage.setItem(THEME_STORAGE_KEY, "dark");
    new Function(THEME_INIT_SCRIPT)();
    expect(root()).toHaveAttribute("data-theme", "dark");
    expect(root()).toHaveAttribute("data-seed-user-color-scheme", "dark");

    root().removeAttribute("data-theme");
    localStorage.setItem(THEME_STORAGE_KEY, "<script>");
    new Function(THEME_INIT_SCRIPT)();
    expect(root()).not.toHaveAttribute("data-theme");
    expect(root()).toHaveAttribute("data-seed-user-color-scheme", "light"); // 저장한 값이 없으면 운영체제 설정(라이트)
  });

  it("[TECH] 고른 적이 없으면 SEED 색 모드도 운영체제의 다크 설정을 따른다", () => {
    mockSystemDark(true);
    new Function(THEME_INIT_SCRIPT)();
    expect(root()).toHaveAttribute("data-seed-user-color-scheme", "dark");
  });
});
