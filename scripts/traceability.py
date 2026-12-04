#!/usr/bin/env python3
"""요구사항과 테스트 대응표를 만든다 (Issue #23, docs/03-testing.md 2장).

    python scripts/traceability.py           # docs/08-traceability.md를 다시 쓴다
    python scripts/traceability.py --check   # 파일이 최신이 아니면 종료 코드 1 (쓰지 않음)

입력
- 요구사항: docs/01-spec.md의 표에서 `| REQ-XXX-NN | 이름 | ...` 줄
- 테스트 이름: 백엔드 Kotlin(`fun `...``), 프론트 Vitest(`it(...)`, `test(...)`), E2E Playwright(`test(...)`)에서
  REQ-[A-Z]+-[0-9]+ 를 찾는다. 파라미터화 테스트는 이름 하나를 한 개로 센다
- 백엔드 통합 테스트: `IntegrationTest()`를 상속하거나 `@Tag("integration")`이 붙은 파일

같은 입력이면 같은 출력이 나오도록 모든 목록을 정렬하고 시각 같은 값은 넣지 않는다.
"""
from __future__ import annotations

import re
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs" / "01-spec.md"
OUTPUT = ROOT / "docs" / "08-traceability.md"

REQ_ID = re.compile(r"REQ-[A-Z]+-[0-9]+")
SPEC_ROW = re.compile(r"^\|\s*(REQ-[A-Z]+-[0-9]+)\s*\|\s*([^|]+?)\s*\|")
KOTLIN_TEST = re.compile(r"fun\s+`([^`]+)`")
TS_TEST = re.compile(r"""\b(?:it|test)(?:\.each\([^)]*\))?\(\s*(["'`])(.+?)\1""")

LAYERS = ["단위", "통합", "프론트", "E2E"]

# 모듈이 구현되었는지 판단하는 경로. 하나라도 있으면 구현된 것으로 본다 (모듈 Issue가 병합되면 여기에 경로가 생긴다).
MODULE_PATHS = {
    "AUTH": ["backend/src/main/kotlin/com/mockinterview/auth"],
    "JD": ["backend/src/main/kotlin/com/mockinterview/jobposting"],
    "ITV": ["backend/src/main/kotlin/com/mockinterview/interview"],
    "EVAL": ["backend/src/main/kotlin/com/mockinterview/evaluation"],
    "LLM": ["backend/src/main/kotlin/com/mockinterview/llm"],
    "PII": ["backend/src/main/kotlin/com/mockinterview/privacy/domain/PiiMasker.kt"],
    "INJ": ["backend/src/main/kotlin/com/mockinterview/llm/domain/InjectionDetector.kt"],
    "CRD": ["backend/src/main/kotlin/com/mockinterview/credit"],
    "RES": ["backend/src/main/kotlin/com/mockinterview/resume"],
    "ANA": ["backend/src/main/kotlin/com/mockinterview/analysis"],
    "RT": ["frontend/src/features/streaming"],
    "RET": ["backend/src/main/kotlin/com/mockinterview/privacy/application/RetentionService.kt",
            "backend/src/main/kotlin/com/mockinterview/privacy/domain/RetentionPolicy.kt"],
    "SHR": ["backend/src/main/kotlin/com/mockinterview/share"],
    "ADM": ["backend/src/main/kotlin/com/mockinterview/admin"],
    "GRW": ["backend/src/main/kotlin/com/mockinterview/growth"],
    "VOI": ["frontend/src/features/voice"],
}

# 모듈은 있지만 요구사항 하나가 별도 Issue로 남은 경우. 이 경로가 생기면 구현된 것으로 본다.
REQUIREMENT_PATHS = {
    "REQ-CRD-02": ["backend/src/main/kotlin/com/mockinterview/credit/api/PurchaseController.kt"],  # Issue #13
}


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def rel(path: Path) -> str:
    return path.relative_to(ROOT).as_posix()


def load_requirements() -> dict[str, str]:
    reqs: dict[str, str] = {}
    for line in read(SPEC).splitlines():
        m = SPEC_ROW.match(line)
        if m:
            reqs[m.group(1)] = m.group(2).strip()
    return reqs


def collect_tests() -> list[tuple[str, str, str]]:
    """(계층, 테스트 이름, 파일) 목록"""
    tests: list[tuple[str, str, str]] = []
    for path in sorted((ROOT / "backend" / "src" / "test").rglob("*.kt")):
        text = read(path)
        layer = "통합" if ("IntegrationTest()" in text or '@Tag("integration")' in text) else "단위"
        tests += [(layer, name, rel(path)) for name in KOTLIN_TEST.findall(text)]
    frontend = [p for p in (ROOT / "frontend" / "src").rglob("*") if re.search(r"\.test\.tsx?$", p.name)]
    for path in sorted(frontend):
        tests += [("프론트", m.group(2), rel(path)) for m in TS_TEST.finditer(read(path))]
    for path in sorted((ROOT / "e2e" / "tests").rglob("*.spec.ts")):
        tests += [("E2E", m.group(2), rel(path)) for m in TS_TEST.finditer(read(path))]
    return tests


def module_of(req_id: str) -> str:
    return req_id.split("-")[1]


def implemented(req_id: str) -> bool:
    paths = REQUIREMENT_PATHS.get(req_id) or MODULE_PATHS.get(module_of(req_id), [])
    return any((ROOT / p).exists() for p in paths)


def cell(text: str) -> str:
    return text.replace("|", "\\|").replace("\n", " ")


def render() -> str:
    reqs = load_requirements()
    tests = collect_tests()
    by_req: dict[str, dict[str, set[str]]] = defaultdict(lambda: defaultdict(set))
    unknown: dict[str, set[str]] = defaultdict(set)
    for layer, name, path in tests:
        for req_id in sorted(set(REQ_ID.findall(name))):
            if req_id in reqs:
                by_req[req_id][layer].add(name)
            else:
                unknown[req_id].add(f"{path}: {name}")

    covered = [r for r in reqs if by_req.get(r)]
    missing = [r for r in reqs if not by_req.get(r)]
    not_built = [r for r in missing if not implemented(r)]
    layer_totals = {layer: sum(len(by_req[r][layer]) for r in covered) for layer in LAYERS}

    out: list[str] = []
    out.append("# 요구사항과 테스트 대응표")
    out.append("")
    out.append("> 자동 생성 파일이다. 직접 고치지 않고 `python scripts/traceability.py`로 다시 만든다.")
    out.append("> 기준: `docs/01-spec.md`의 요구사항 표, 테스트 이름의 REQ-ID (docs/03-testing.md 2장).")
    out.append("")
    out.append("## 요약")
    out.append("")
    out.append("| 항목 | 값 |")
    out.append("|------|-----|")
    out.append(f"| 요구사항 | {len(reqs)}개 |")
    out.append(f"| 테스트가 있는 요구사항 | {len(covered)}개 |")
    out.append(f"| 테스트가 없는 요구사항 | {len(missing)}개 (미구현 {len(not_built)}개, 구현됨 {len(missing) - len(not_built)}개) |")
    totals = ", ".join(f"{layer} {layer_totals[layer]}" for layer in LAYERS)
    out.append(f"| 요구사항에 연결된 테스트 이름 | {totals} |")
    out.append("")
    out.append("계층: 단위(백엔드 단위, 아키텍처), 통합(백엔드 Testcontainers), 프론트(Vitest), E2E(Playwright). 한 테스트가 여러 요구사항을 검증하면 각각에 센다.")
    out.append("")
    out.append("## 요구사항별 테스트")
    out.append("")
    out.append("| ID | 요구사항 | " + " | ".join(LAYERS) + " | 대표 테스트 |")
    out.append("|----|----------|" + "|".join("---:" for _ in LAYERS) + "|-------------|")
    for req_id, title in reqs.items():
        layers = by_req.get(req_id, {})
        counts = " | ".join(str(len(layers.get(layer, ()))) for layer in LAYERS)
        sample = next((sorted(layers[layer])[0] for layer in LAYERS if layers.get(layer)), "")
        out.append(f"| {req_id} | {cell(title)} | {counts} | {cell(sample) if sample else '없음'} |")
    out.append("")
    out.append("## 테스트가 없는 요구사항")
    out.append("")
    if missing:
        out.append("| ID | 요구사항 | 상태 |")
        out.append("|----|----------|------|")
        for req_id in missing:
            state = "미구현" if req_id in not_built else "구현됨, 테스트 없음"
            out.append(f"| {req_id} | {cell(reqs[req_id])} | {state} |")
    else:
        out.append("없음")
    out.append("")
    out.append("## 기획서에 없는 REQ-ID를 쓴 테스트")
    out.append("")
    if unknown:
        out.append("| ID | 테스트 |")
        out.append("|----|--------|")
        for req_id in sorted(unknown):
            for item in sorted(unknown[req_id]):
                out.append(f"| {req_id} | {cell(item)} |")
    else:
        out.append("없음")
    out.append("")
    return "\n".join(out)


def main(argv: list[str]) -> int:
    content = render()
    if "--check" in argv:
        current = read(OUTPUT) if OUTPUT.exists() else ""
        if current != content:
            print(f"{rel(OUTPUT)}가 최신이 아닙니다. python scripts/traceability.py 로 다시 만드세요.")
            return 1
        print(f"{rel(OUTPUT)} 최신")
        return 0
    OUTPUT.write_text(content, encoding="utf-8", newline="\n")
    print(f"{rel(OUTPUT)} 갱신")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
