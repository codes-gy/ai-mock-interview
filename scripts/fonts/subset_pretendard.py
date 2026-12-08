"""Pretendard 가변 글꼴에서 자주 쓰는 글자만 남긴 가벼운 woff2를 만든다.

전체 파일(약 2MB)을 그대로 받으면 첫 화면이 늦게 뜬다. 패키지에는 글자 범위별로 나눈 파일이 없어서 직접 만든다.
남기는 글자: 완성형 한글 2,350자(KS X 1001), 화면 소스에 쓰인 한글, 영문과 숫자, 문장 부호, 한글 자모, 전각 기호.
그 밖의 드문 글자는 시스템 글꼴(맑은 고딕 등)로 보인다.

    pip install fonttools brotli
    python scripts/fonts/subset_pretendard.py
"""
import pathlib
import re

from fontTools import subset

ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / "frontend/node_modules/pretendard/dist/web/variable/woff2/PretendardVariable.woff2"
OUT = ROOT / "frontend/src/app/fonts/UiSansSubset.woff2"
# OFL의 예약 글꼴 이름(Pretendard)은 변형본(글자를 줄인 파일)에 쓸 수 없어 다른 이름을 붙인다
RENAMED_FAMILY = "MockInterview UI Sans"


def ks_x_1001_hangul() -> set[str]:
    chars = set()
    for lead in range(0xB0, 0xC9):
        for trail in range(0xA1, 0xFF):
            try:
                chars.add(bytes([lead, trail]).decode("euc-kr"))
            except UnicodeDecodeError:
                pass
    return chars


def source_hangul() -> set[str]:
    chars = set()
    for path in (ROOT / "frontend/src").rglob("*.ts*"):
        chars.update(re.findall(r"[\uac00-\ud7a3]", path.read_text(encoding="utf-8")))
    return chars


def rename(font, family: str) -> None:
    """글꼴 안의 이름 정보(가족, 전체 이름, PostScript 이름)를 바꾼다. 저작권과 라이선스 문구는 그대로 둔다"""
    ps = family.replace(" ", "")
    for record in font["name"].names:
        if record.nameID in (1, 16):
            record.string = family
        elif record.nameID in (3, 4):
            record.string = f"{family} Regular" if record.nameID == 4 else f"{ps}-Subset"
        elif record.nameID == 6:
            record.string = ps


def main() -> None:
    text = ks_x_1001_hangul() | source_hangul()
    unicodes = {ord(c) for c in text}
    ranges = [(0x20, 0x7E), (0xA0, 0xFF), (0x2010, 0x205E), (0x2190, 0x21FF), (0x3000, 0x303F), (0x3131, 0x318E), (0xFF01, 0xFF5E)]
    for start, end in ranges:
        unicodes.update(range(start, end + 1))

    options = subset.Options()
    options.flavor = "woff2"
    options.layout_features = ["*"]
    options.name_IDs = ["*"]
    options.notdef_outline = True
    font = subset.load_font(str(SRC), options)
    subsetter = subset.Subsetter(options)
    subsetter.populate(unicodes=unicodes)
    subsetter.subset(font)
    rename(font, RENAMED_FAMILY)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    subset.save_font(font, str(OUT), options)
    print(f"{OUT.relative_to(ROOT)}: {OUT.stat().st_size:,} bytes, {len(text):,} 한글")


if __name__ == "__main__":
    main()
