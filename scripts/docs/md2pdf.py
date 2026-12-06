"""docs/*.md 를 PDF로 변환한다.

사용법:
    python -m pip install markdown          # 최초 1회
    python scripts/docs/md2pdf.py docs/01-spec.md docs/기획서.pdf [docs/02-architecture.md docs/아키텍처설계서.pdf ...]

동작:
    1. Markdown을 HTML로 변환 (표, 코드 블록, 목차 앵커)
    2. 문서에서 참조한 로컬 SVG 이미지(![...](images/x.svg))는 HTML 안에 직접 넣는다
    3. Microsoft Edge 또는 Chrome 헤드리스 모드로 A4 PDF 출력
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

import markdown

CSS = """
@page { size: A4; margin: 16mm 14mm 18mm 14mm; }
* { box-sizing: border-box; }
body { font-family: 'Malgun Gothic', 'Apple SD Gothic Neo', 'Noto Sans KR', sans-serif; font-size: 9.6pt;
       line-height: 1.55; color: #1f2328; background: #fff; }
h1 { font-size: 22pt; margin: 0 0 14px; padding-bottom: 10px; border-bottom: 3px solid #2f5bea; }
h2 { font-size: 14pt; margin: 26px 0 10px; padding: 6px 10px; background: #eef2fe;
     border-left: 5px solid #2f5bea; break-after: avoid; }
h3 { font-size: 11.5pt; margin: 18px 0 8px; color: #2f5bea; break-after: avoid; }
h4 { font-size: 10pt; margin: 14px 0 6px; break-after: avoid; }
p, li { margin: 4px 0; }
blockquote { margin: 10px 0; padding: 8px 12px; background: #f6f8fa; border-left: 4px solid #8c959f; color: #444; }
blockquote p { margin: 2px 0; }
table { width: 100%; border-collapse: collapse; margin: 8px 0 12px; font-size: 8.8pt; }
thead { display: table-header-group; }
tr { break-inside: avoid; }
th { background: #f0f3f9; font-weight: 700; text-align: left; }
th, td { border: 1px solid #d0d7de; padding: 5px 7px; vertical-align: top; }
td:first-child { white-space: nowrap; }
code { font-family: Consolas, 'D2Coding', monospace; font-size: 8.6pt; background: #f3f4f6;
       padding: 1px 4px; border-radius: 3px; }
pre { background: #f6f8fa; border: 1px solid #d0d7de; border-radius: 6px; padding: 10px 12px;
      font-size: 8.2pt; line-height: 1.45; white-space: pre-wrap; break-inside: avoid; }
pre code { background: none; padding: 0; font-family: Consolas, 'Malgun Gothic', monospace; }
a { color: #2f5bea; text-decoration: none; }
hr { border: none; border-top: 1px solid #d0d7de; margin: 18px 0; }
figure.svg { margin: 12px 0; text-align: center; break-inside: avoid; }
figure.svg svg { max-width: 100%; height: auto; }
"""

BROWSERS = [
    r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
    r"C:\Program Files\Microsoft\Edge\Application\msedge.exe",
    r"C:\Program Files\Google\Chrome\Application\chrome.exe",
    "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
    "google-chrome", "chromium", "chromium-browser", "msedge",
]


def slugify(value: str, separator: str) -> str:
    value = re.sub(r"[^\w\s-]", "", value).strip().lower()
    return re.sub(r"\s+", separator, value)


def inline_svgs(text: str, base: Path) -> str:
    def repl(m: re.Match) -> str:
        path = (base / m.group(2)).resolve()
        if path.suffix.lower() != ".svg" or not path.exists():
            return m.group(0)
        svg = path.read_text(encoding="utf-8")
        svg = re.sub(r"<\?xml[^>]*\?>", "", svg)
        return f'\n<figure class="svg">{svg}</figure>\n'
    return re.sub(r"!\[([^\]]*)\]\(([^)]+)\)", repl, text)


def md_to_html(src: Path) -> str:
    text = src.read_text(encoding="utf-8")
    text = inline_svgs(text, src.parent)
    title_match = re.search(r"^#\s+(.+)$", text, re.M)
    title = title_match.group(1).strip() if title_match else src.stem
    body = markdown.markdown(
        text,
        extensions=["tables", "fenced_code", "toc"],
        extension_configs={"toc": {"slugify": slugify}},
    )
    return (f'<!doctype html><html lang="ko"><head><meta charset="utf-8"><title>{title}</title>'
            f"<style>{CSS}</style></head><body>{body}</body></html>")


def find_browser() -> str:
    for b in BROWSERS:
        if os.path.isabs(b) and os.path.exists(b):
            return b
        found = shutil.which(b)
        if found:
            return found
    sys.exit("Edge 또는 Chrome을 찾을 수 없습니다.")


def html_to_pdf(html: str, out: Path, browser: str) -> None:
    # 예전 PDF가 남아 있으면 브라우저가 실패해도 성공처럼 보이므로 먼저 지운다
    out.unlink(missing_ok=True)
    # 브라우저가 임시 폴더의 파일을 늦게 놓아서 정리가 실패할 수 있다. PDF는 이미 만들어졌으므로 정리 실패는 무시한다
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as tmp:
        html_path = Path(tmp) / "doc.html"
        html_path.write_text(html, encoding="utf-8")
        # 다른 앱(에디터, 에이전트 앱) 안에서 실행하면 Windows 호환성 설정 __COMPAT_LAYER가 물려 온다.
        # 이 값이 있으면 헤드리스 브라우저가 아무 메시지 없이 PDF를 만들지 않는다(이분 탐색으로 확인).
        # 같은 이유로 Chromium 계열 앱의 CHROME_*, ELECTRON_* 변수도 빼고, 임시 폴더는 실제 Windows 경로로 넘긴다
        env = {
            k: v for k, v in os.environ.items()
            if k.upper() != "__COMPAT_LAYER" and not k.upper().startswith(("CHROME_", "ELECTRON_"))
        }
        env.update({"TMP": tmp, "TEMP": tmp})
        subprocess.run(
            [browser, "--headless=new", "--disable-gpu", "--no-pdf-header-footer",
             f"--user-data-dir={Path(tmp) / 'profile'}",
             f"--print-to-pdf={out.resolve()}", html_path.as_uri()],
            check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, env=env,
        )
    if not out.exists() or out.stat().st_size == 0:
        sys.exit(f"PDF 생성 실패: {out}")


def main(argv: list[str]) -> None:
    if len(argv) < 2 or len(argv) % 2:
        sys.exit(__doc__)
    browser = find_browser()
    for src, out in zip(argv[0::2], argv[1::2]):
        html_to_pdf(md_to_html(Path(src)), Path(out), browser)
        print(f"{src} -> {out}")


if __name__ == "__main__":
    main(sys.argv[1:])
