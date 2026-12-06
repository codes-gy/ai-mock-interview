"""문구 규칙 검사와 기계적 수정 (AGENTS.md "문구 규칙")

    python scripts/text/plain_text.py check <파일...>     # 위반 위치 출력, 위반이 있으면 exit 1
    python scripts/text/plain_text.py fix <파일...>       # 기계적으로 고칠 수 있는 것은 고친다
    python scripts/text/plain_text.py repo                # 저장소 전체 검사 (CI와 scripts/verify.sh가 사용)

규칙
- 가운뎃점, 긴 대시, 화살표, 이모지를 쓰지 않는다
- 완료 조건 표기는 [정상] [실패] [경계]
- 커밋 서명 줄(Co-Authored-By 트레일러)과 PR 생성 도구 서명 줄을 붙이지 않는다

fix는 기계적 치환이라 문장이 어색해질 수 있다. 고친 뒤 사람이 읽어 보고 다듬는다.
이 파일에는 금지 문자를 직접 쓰지 않고 코드 번호(chr)로만 다룬다.
"""
import re
import sys
from pathlib import Path

MIDDLE_DOT = chr(0x00B7)
EM_DASH = chr(0x2014)
ARROW = chr(0x2192)

# 완료 조건 기호(체크, 엑스, 자)와 바꿀 글자
MARKERS = {chr(0x2705): "[정상]", chr(0x274C): "[실패]", chr(0x1F4CF): "[경계]"}


def _range(a: int, b: int) -> str:
    return re.escape(chr(a)) + "-" + re.escape(chr(b))


# 그림 문자와 기호 범위. 한글, 한자, 일반 문장 부호는 포함하지 않는다.
EMOJI = re.compile(
    "["
    + _range(0x1F300, 0x1FAFF)
    + _range(0x2600, 0x27BF)
    + _range(0x1F1E6, 0x1F1FF)
    + _range(0x23E9, 0x23FA)
    + "".join(re.escape(chr(c)) for c in (0x2B50, 0x2B06, 0x2B07, 0x2934, 0x2935, 0xFE0F, 0x200D))
    + "]"
)
# 서명 줄: 줄 전체가 트레일러이거나 생성 도구 서명인 경우만 잡는다 (규칙을 설명하는 문장은 잡지 않는다)
SIGNATURE = re.compile(
    r"^[ \t]*(?:Co-Authored-By:[^\n]*Claude[^\n]*|(?:\S+[ \t])?Generated with \[?Claude Code\]?[^\n]*)$\n?",
    re.IGNORECASE | re.MULTILINE,
)
BOLD = re.compile(r"\*\*(.+?)\*\*")
# 코드 표기 두 개 사이의 전이는 "`A`에서 `B`로"
CODE_TRANSITION = re.compile(r"(`[^`]+`)[ \t]*" + ARROW + r"[ \t]*(`[^`]+`)")
# 코드 표기 하나 안의 전이도 같은 형태로
INNER_TRANSITION = re.compile(r"`([^`\s]+)[ \t]*" + ARROW + r"[ \t]*([^`\s]+)`")

FORBIDDEN = [(MIDDLE_DOT, "가운뎃점"), (EM_DASH, "긴 대시"), (ARROW, "화살표")]


def fix_text(text: str, strip_bold: bool = False, markdown: bool = True) -> str:
    """markdown=False(코드 파일)이면 빈 줄과 공백 정리는 하지 않는다."""
    text = SIGNATURE.sub("", text)
    for k, v in MARKERS.items():
        text = text.replace(k, v)
    text = EMOJI.sub("", text)
    prev = None
    while prev != text:
        prev = text
        text = CODE_TRANSITION.sub(r"\1에서 \2로", text, count=1)
    text = INNER_TRANSITION.sub(r"`\1`에서 `\2`로", text)
    text = text.replace(f" {ARROW} ", ", ").replace(ARROW, ", ")
    # 줄 앞쪽의 짧은 이름 뒤에 오는 긴 대시는 제목 구분이므로 콜론으로 바꾼다
    text = re.sub(rf"^([^\n{EM_DASH}]{{1,24}}?)[ \t]+{EM_DASH}[ \t]+", r"\1: ", text, flags=re.MULTILINE)
    text = re.sub(rf"[ \t]+{EM_DASH}[ \t]+", ", ", text)
    text = text.replace(EM_DASH, ", ")
    text = re.sub(rf"[ \t]*{re.escape(MIDDLE_DOT)}[ \t]*", ", ", text)
    # 기호를 바꾼 뒤 남은 공백만 정리한다. 줄바꿈은 건드리지 않는다
    text = re.sub(r"\[(정상|실패|경계)\][ \t]{2,}", r"[\1] ", text)
    if markdown:
        text = re.sub(r"^(#+|[-*]|\d+\.)[ \t]{2,}", r"\1 ", text, flags=re.MULTILINE)
        text = re.sub(r"[ \t]+\n", "\n", text)
        text = re.sub(r"\n{3,}", "\n\n", text)
    if strip_bold:
        text = BOLD.sub(r"\1", text)
    return text


def violations(text: str):
    for lineno, line in enumerate(text.splitlines(), 1):
        for ch, name in FORBIDDEN:
            if ch in line:
                yield lineno, name, line.strip()
        if any(k in line for k in MARKERS):
            yield lineno, "완료 조건 기호", line.strip()
        elif EMOJI.search(line):
            yield lineno, "이모지", line.strip()
        if SIGNATURE.search(line):
            yield lineno, "서명 줄", line.strip()


# 저장소 전체 검사에서 빼는 파일
# - 생성된 파일(API 문서, 프론트 타입, 잠금 파일), 바이너리
# - Next.js가 자동으로 다시 쓰는 frontend/AGENTS.md
# - 이미 적용된 DB 마이그레이션: 주석만 바꿔도 Flyway 체크섬이 달라져 기존 DB가 시작되지 않는다
# - 공격 문장처럼 원문을 그대로 담아야 하는 테스트 데이터
# - 이 스크립트 자신
REPO_EXCLUDE = re.compile(
    r"(^frontend/AGENTS\.md$|package-lock\.json$|\.(pdf|png|jpg|ico|jar|svg|woff2?|ttf|otf)$|gradlew(\.bat)?$"
    r"|^openapi/openapi\.json$|schema\.d\.ts$|/db/migration/|/resources/injection/|^scripts/text/plain_text\.py$)"
)


def repo_files() -> list[str]:
    import subprocess

    # -z: 한글 같은 비ASCII 파일 이름을 따옴표와 8진수 이스케이프 없이 그대로 받는다
    # (기본 설정의 git은 "docs/\352\270..." 형태로 출력해서 제외 규칙과 파일 열기가 모두 어긋난다)
    out = subprocess.run(["git", "ls-files", "-z"], capture_output=True, text=True, encoding="utf-8", check=True).stdout
    return [f for f in out.split("\0") if f and not REPO_EXCLUDE.search(f)]


def main(argv: list[str]) -> int:
    if argv[:1] == ["repo"]:
        # 저장소에서 추적하는 파일 전체 검사 (CI, scripts/verify.sh)
        argv = ["check", *repo_files()]
    if len(argv) < 2 or argv[0] not in ("check", "fix"):
        print(__doc__)
        return 2
    mode, files = argv[0], argv[1:]
    bad = 0
    for f in files:
        p = Path(f)
        text = p.read_text(encoding="utf-8")
        if mode == "fix":
            new = fix_text(text, markdown=p.suffix.lower() == ".md")
            if new != text:
                # Windows에서도 줄바꿈을 LF로 쓴다 (셸 스크립트가 CRLF가 되면 실행이 깨진다)
                p.write_text(new, encoding="utf-8", newline="\n")
                print(f"고침: {f}")
        else:
            for lineno, name, line in violations(text):
                bad += 1
                print(f"{f}:{lineno}: {name}: {line[:120]}")
    if mode == "check" and bad:
        print(f"\n문구 규칙 위반 {bad}건 (AGENTS.md 문구 규칙). 기계적 수정: python scripts/text/plain_text.py fix <파일>")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
