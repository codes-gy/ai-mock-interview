"""기획서(docs/01-spec.md)의 요구사항 표에서 GitHub Issue를 만든다.

    python scripts/issues/create_from_spec.py --dry-run    # 만들 Issue 본문만 출력
    python scripts/issues/create_from_spec.py              # 실제 생성 (gh CLI 필요)

- Issue 목록과 묶음, 선행 관계는 아래 PLAN에서 정의한다.
- 완료 조건은 기획서 표의 [정상] [실패] [경계] 항목을 그대로 체크리스트로 옮긴다 (손으로 옮기다 누락되지 않게).
- 선행 Issue는 생성 순서대로 번호를 받아 본문에 연결한다.
"""
import argparse
import json
import re
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SPEC = ROOT / "docs" / "01-spec.md"
REPO = "codes-gy/ai-mock-interview"

# key, 제목, 라벨, 요구사항 ID 목록, 선행 key 목록, 범위(백엔드/프론트/E2E), 추가 메모
PLAN = [
    ("auth", "[auth] 회원가입, 로그인, JWT 쿠키, 데모 로그인", ["module:auth", "P0"],
     ["REQ-AUTH-01", "REQ-AUTH-02", "REQ-AUTH-03", "REQ-AUTH-04", "REQ-AUTH-05"], [],
     {"백엔드": "auth 패키지, users 테이블, JWT HttpOnly 쿠키(ADR-003), Origin 검사, 역할(USER/ADMIN), 데모 계정",
      "프론트": "/signup, /login, 데모 로그인 버튼, 로그인 상태에 따른 화면 이동",
      "E2E": "S1 앞부분(가입, 로그인)"},
     "REQ-AUTH-01의 '가입 시 이용권 3개 지급' 항목은 원장이 필요하므로 '[credit] 이용권 원장, 차감, 환불' Issue에서 구현하고 검증한다. 이 Issue에서는 나머지 항목을 완료 조건으로 본다."),
    ("llm", "[llm] LLM 게이트웨이와 가짜 LLM", ["module:llm", "P0"],
     ["REQ-LLM-01", "REQ-LLM-02", "REQ-LLM-03", "REQ-LLM-04", "REQ-LLM-05"], [],
     {"백엔드": "LlmGateway(유일한 입구, ADR-004), LlmClient 인터페이스, FakeLlmClient와 장애 시나리오(ADR-005), 타임아웃, 재시도, 작업별 출력 스키마 검증, llm_call_logs",
      "프론트": "없음",
      "E2E": "없음 (다른 모듈의 E2E가 가짜 LLM을 사용)"},
     "마스킹(PII)과 인젝션 방어(INJ)가 끼어들 자리를 게이트웨이 파이프라인에 미리 만들어 둔다 (아키텍처 설계서 3.3절)."),
    ("pii", "[privacy] 개인정보 마스킹", ["module:privacy", "P0"],
     ["REQ-PII-01", "REQ-PII-02", "REQ-PII-03", "REQ-PII-04", "REQ-PII-05", "REQ-PII-06", "REQ-PII-07"], ["llm"],
     {"백엔드": "privacy.domain.PiiMasker(순수 함수), 게이트웨이 1단계 연결, 우회 경로 없음 검증",
      "프론트": "없음 (이력서 화면의 마스킹본 표시는 이력서 Issue)",
      "E2E": "없음"},
     "순수 함수라 속성 기반 테스트와 변이 테스트 대상이다. 오탐 금지 사례를 반드시 테스트한다."),
    ("inj", "[injection] 프롬프트 인젝션 방어", ["module:injection", "P0"],
     ["REQ-INJ-01", "REQ-INJ-02", "REQ-INJ-03", "REQ-INJ-04", "REQ-INJ-05"], ["llm"],
     {"백엔드": "InjectionGuard(입력), OutputGuard(출력), 공격, 정상 문장 세트(src/test/resources/injection), injection_events",
      "프론트": "인젝션 경고 표시 컴포넌트 (공고, 이력서 화면에서 사용)",
      "E2E": "S4"},
     ""),
    ("credit", "[credit] 이용권 원장, 차감, 환불", ["module:credit", "P0"],
     ["REQ-CRD-01", "REQ-CRD-03", "REQ-CRD-04", "REQ-CRD-05"], ["auth"],
     {"백엔드": "credit_wallets, credit_ledger(추가 전용), 행 잠금 차감(ADR-006), 멱등 환불, 가입 시 3개 지급",
      "프론트": "/credits 잔액과 내역, 헤더 잔액 표시",
      "E2E": "S2(실패 시 환불)"},
     "기획서에서는 CRD가 P1이지만 면접 시작(REQ-ITV-01)이 차감에 의존하므로 원장, 차감, 환불은 P0로 당긴다. 모의 결제 충전(REQ-CRD-02)은 별도 Issue."),
    ("jd", "[jobposting] 공고 등록, 역량 추출, 질문 세트 생성", ["module:jobposting", "P0"],
     ["REQ-JD-01", "REQ-JD-02", "REQ-JD-03", "REQ-JD-04"], ["auth", "llm"],
     {"백엔드": "job_postings, competencies, 역량 추출, 질문 생성 LLM 작업(게이트웨이 경유)",
      "프론트": "/job-postings 목록, 등록, 상세(역량), 길이 검증",
      "E2E": "S1 공고 등록"},
     ""),
    ("itv", "[interview] 면접 세션 상태 머신, 답변 제출, 제한 시간", ["module:interview", "P0"],
     ["REQ-ITV-01", "REQ-ITV-02", "REQ-ITV-03", "REQ-ITV-04", "REQ-ITV-05", "REQ-ITV-06", "REQ-ITV-07", "REQ-ITV-08", "REQ-LLM-06"],
     ["jd", "credit"],
     {"백엔드": "interviews, questions, answers, 상태 머신(기획서 8장), 멱등 답변 제출, 서버 시간 기준 제한 시간, 하루 시작 상한",
      "프론트": "/interviews/new, /interviews/[id] 진행 화면(타이머, 답변, 꼬리 질문, 이어하기)",
      "E2E": "S1 면접 진행, S2"},
     "동시성 테스트: 잔액 1개에서 동시 시작 2건, 같은 답변 동시 제출."),
    ("eval", "[evaluation] 채점, 총점, 등급, 리포트", ["module:evaluation", "P0"],
     ["REQ-EVAL-01", "REQ-EVAL-02", "REQ-EVAL-03", "REQ-EVAL-04", "REQ-EVAL-05"], ["itv"],
     {"백엔드": "evaluations, competency_scores, 채점 LLM 작업, 총점, 등급 계산(domain 순수 함수), 재평가",
      "프론트": "/interviews/[id]/report 리포트, 평가 중, 평가 실패(재평가) 상태",
      "E2E": "S1 리포트 확인"},
     "등급 경계 90, 75, 60, 40의 포함 여부를 모두 테스트한다. 변이 테스트 대상."),
    ("deploy", "[infra] 배포: Vercel + Heroku + 배포 워크플로", ["infra", "P0"],
     [], [],
     {"백엔드": "Heroku 컨테이너 배포 워크플로(main 병합 + CI 통과 시), Basic dyno, Heroku Postgres, 환경변수",
      "프론트": "Vercel 프로젝트(Root Directory=frontend), BACKEND_URL",
      "E2E": "배포 후 스모크: 헬스 체크, 프록시 경유 SSE 동작 확인(ADR-003 검증 필요 항목)"},
     "계정, 결제, 비밀 값 설정은 사람이 한다 (AGENTS.md 인계 조건). 에이전트는 워크플로와 문서를 준비한다."),
    ("e2e-p0", "[e2e] 핵심 시나리오 S1, S2, S4", ["P0"],
     [], ["eval", "inj"],
     {"백엔드": "E2E용 가짜 LLM 시나리오 전환 방법",
      "프론트": "없음",
      "E2E": "S1(가입, 공고, 면접, 리포트), S2(LLM 장애, 실패, 환불), S4(인젝션 탐지, 정상 채점)"},
     "기획서 4장의 시나리오를 그대로 검증한다. 테스트마다 새 사용자를 만든다 (테스트 데이터 독립)."),
    ("purchase", "[credit] 모의 결제 충전", ["module:credit", "P1"],
     ["REQ-CRD-02"], ["credit"],
     {"백엔드": "모의 PG(승인, 실패, 지연), 멱등 키, 묶음 5/10/30",
      "프론트": "/credits 충전, 결제 실패 표시",
      "E2E": "충전 후 면접 시작"},
     ""),
    ("res", "[resume] 이력서 업로드, 경험 추출, 부족 역량, 맞춤 질문", ["module:resume", "P1"],
     ["REQ-RES-01", "REQ-RES-02", "REQ-RES-03", "REQ-RES-04"], ["pii", "jd"],
     {"백엔드": "resumes(원본은 DB, ADR-008), PDF 텍스트 추출, 경험 추출, 부족 역량 분석, 질문 배분(40% 올림)",
      "프론트": "/resumes 업로드, 목록, 상세(마스킹본, 부족 역량), 면접 시작 시 이력서 선택",
      "E2E": "S1에 이력서 단계 추가"},
     ""),
    ("ana", "[analysis] 답변 분석 지표", ["module:analysis", "P1"],
     ["REQ-ANA-01", "REQ-ANA-02", "REQ-ANA-03", "REQ-ANA-04", "REQ-ANA-05"], ["itv"],
     {"백엔드": "analysis.domain(순수 함수), answer_metrics 저장",
      "프론트": "리포트의 답변 지표 표시",
      "E2E": "리포트에 지표 표시 확인"},
     "LLM을 쓰지 않는 결정적 로직. 습관어 부분 일치 오탐('사실상', '음식')을 반드시 테스트한다. 변이 테스트 대상."),
    ("rt", "[realtime] 질문, 피드백 실시간 스트리밍 (SSE)", ["module:realtime", "P1"],
     ["REQ-RT-01", "REQ-RT-02", "REQ-RT-03"], ["itv", "deploy"],
     {"백엔드": "SseEmitter, 15초 heartbeat(Heroku 55초 제한), 재연결 시 완성본 재전송",
      "프론트": "면접 화면 스트리밍 표시, 연결 끊김 처리",
      "E2E": "스트리밍 표시, 재연결"},
     "배포 환경에서 Vercel 프록시 경유 SSE가 동작하는지 확인하고 ADR-003 상태를 갱신한다."),
    ("ret", "[retention] 개인정보 보관, 파기, 회원 탈퇴", ["module:retention", "P1"],
     ["REQ-RET-01", "REQ-RET-02", "REQ-RET-03", "REQ-RET-04", "REQ-RET-05"], ["res"],
     {"백엔드": "파기 스케줄러(@Scheduled, 멱등), purge_runs, 탈퇴 시 삭제, 원장 익명화",
      "프론트": "/settings 데이터 삭제, 회원 탈퇴 확인",
      "E2E": "탈퇴 후 로그인, 조회 불가"},
     "30일 경계(29일 23시 59분 유지, 30일 0분 삭제)는 MutableClock으로 검증한다."),
    ("shr", "[share] 리포트 공유 링크", ["module:share", "P2"],
     ["REQ-SHR-01", "REQ-SHR-02", "REQ-SHR-03", "REQ-SHR-04"], ["eval"],
     {"백엔드": "share_links(토큰 해시 저장), 만료, 취소, 열람 기록", "프론트": "리포트의 공유 링크 관리, /share/[token]", "E2E": "S3"},
     ""),
    ("adm", "[admin] 운영 대시보드", ["module:admin", "P2"],
     ["REQ-ADM-01", "REQ-ADM-02", "REQ-ADM-03", "REQ-ADM-04"], ["llm", "inj", "ret"],
     {"백엔드": "/api/admin/metrics 집계", "프론트": "/admin 대시보드", "E2E": "S5"},
     ""),
    ("grw", "[growth] 성장 추적, 약점 재출제", ["module:growth", "P2"],
     ["REQ-GRW-01", "REQ-GRW-02"], ["eval"],
     {"백엔드": "/api/growth, 약한 역량 우선 출제", "프론트": "/dashboard 점수 추이", "E2E": "없음"},
     ""),
    ("voi", "[voice] 음성 면접", ["module:voice", "P2"],
     ["REQ-VOI-01", "REQ-VOI-02", "REQ-VOI-03"], ["itv"],
     {"백엔드": "없음", "프론트": "브라우저 음성 인식, 합성, 실패 시 텍스트 전환", "E2E": "S6 (Playwright 가짜 미디어 장치)"},
     "일정이 밀리면 가장 먼저 덜어낸다 (기획서 5장 범위 축소 순서)."),
    ("fi", "[test] 결함 주입 실험 FI-1–FI-6", ["test", "P1"],
     [], ["credit", "itv", "eval", "pii", "ret", "shr"],
     {"백엔드": "테스트 전략 6장의 결함을 하나씩 넣은 PR을 만들고 CI 실패와 병합 차단을 기록", "프론트": "없음", "E2E": "없음"},
     "결함 주입 PR에는 fault-injection 라벨을 달고 병합하지 않고 닫는다. 결과는 docs/05-dev-log.md에 기록. 해당 모듈이 병합된 것부터 순서대로 진행한다."),
    ("adv", "[test] 변이 테스트(PIT), 부하 테스트(k6), 대응표 생성", ["test", "P1"],
     [], ["itv", "eval", "pii", "ana"],
     {"백엔드": "PIT(domain 패키지), k6 면접 시작 몰림 시나리오, 요구사항-테스트 대응표 생성 스크립트", "프론트": "없음", "E2E": "없음"},
     "결과(변이 점수, 살아남은 변이 분석, 부하 결과)는 docs/03-testing.md 11장에 기록한다."),
    ("docs", "[docs] README, 제출 문서, 시연 영상", ["docs", "P0"],
     [], ["e2e-p0", "deploy"],
     {"백엔드": "없음", "프론트": "없음", "E2E": "없음"},
     "공모전 README 안내 1–5장 항목을 모두 채운다: 배포 주소, 영상 링크, 테스트 계정, 실행, 테스트 명령, 대응표, 커버리지, 미검증 영역, 에이전트 구조, CI 결과."),
]

def parse_spec() -> dict[str, tuple[str, str, str]]:
    """REQ ID, (모듈 절 제목, 요구사항, 완료 조건)."""
    reqs, section = {}, ""
    for line in SPEC.read_text(encoding="utf-8").splitlines():
        if line.startswith("### 6."):
            section = line.removeprefix("### ").strip()
        m = re.match(r"^\|\s*(REQ-[A-Z]+-\d+)\s*\|\s*(.+?)\s*\|\s*(.+?)\s*\|\s*$", line)
        if m:
            reqs[m.group(1)] = (section, m.group(2), m.group(3))
    return reqs

def checklist(criteria: str) -> list[str]:
    old_markers = "|".join(chr(c) for c in (0x2705, 0x274C, 0x1F4CF))  # 예전 기획서 표기 호환
    parts = re.split(r"(?=\[정상\]|\[실패\]|\[경계\]|" + old_markers + ")", criteria)
    return [p.strip() for p in parts if p.strip()]

def body(entry, reqs, numbers) -> str:
    key, title, labels, ids, deps, scope, note = entry
    lines = []
    if ids:
        sections = sorted({reqs[i][0] for i in ids})
        lines += ["## 요구사항", "", f"- 기획서: `docs/01-spec.md` {', '.join(sections)}", "",
                  "| ID | 요구사항 |", "|----|----------|"]
        lines += [f"| {i} | {reqs[i][1]} |" for i in ids]
        lines += ["", "## 완료 조건", "",
                  "기획서의 [정상] 정상, [실패] 실패, [경계] 경계값 항목. 항목마다 테스트가 하나 이상 있어야 하고, 테스트 이름에 REQ-ID를 넣는다.", ""]
        for i in ids:
            lines.append(f"**{i}**")
            lines += [f"- [ ] {c}" for c in checklist(reqs[i][2])]
            lines.append("")
    lines += ["## 구현 범위", ""] + [f"- {k}: {v}" for k, v in scope.items()] + [""]
    lines += ["## 참고", ""]
    lines.append("- 선행 Issue: " + (", ".join(f"#{numbers[d]}" for d in deps) if deps else "없음"))
    if note:
        lines.append(f"- {note}")
    lines += ["- 공통 완료 조건: `scripts/verify.sh` 통과, PR 필수 CI 4개 통과, PR 템플릿 작성 (AGENTS.md)"]
    return "\n".join(lines) + "\n"

def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    reqs = parse_spec()
    used = {i for e in PLAN for i in e[3]}
    missing = sorted(set(reqs) - used, key=lambda s: (s.split("-")[1], int(s.split("-")[2])))
    unknown = sorted(used - set(reqs))
    if unknown:
        sys.exit(f"기획서에 없는 ID: {unknown}")
    print(f"기획서 요구사항 {len(reqs)}개 중 Issue에 배정 {len(used)}개, 미배정 {missing or '없음'}", file=sys.stderr)

    numbers: dict[str, int] = {}
    for idx, entry in enumerate(PLAN):
        key, title, labels = entry[0], entry[1], entry[2]
        if args.dry_run:
            numbers[key] = 1000 + idx
            print(f"\n===== {title}  {labels}\n{body(entry, reqs, numbers)}")
            continue
        with tempfile.NamedTemporaryFile("w", encoding="utf-8", suffix=".md", delete=False) as f:
            f.write(body(entry, reqs, numbers))
            path = f.name
        out = subprocess.run(
            ["gh", "issue", "create", "-R", REPO, "--title", title, "--body-file", path,
             *sum((["--label", l] for l in labels), [])],
            capture_output=True, text=True, encoding="utf-8", check=True,
        ).stdout.strip()
        numbers[key] = int(out.rsplit("/", 1)[1])
        print(f"#{numbers[key]} {title}")
    if not args.dry_run:
        print(json.dumps(numbers, ensure_ascii=False))

if __name__ == "__main__":
    main()
