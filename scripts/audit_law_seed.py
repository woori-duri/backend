"""Audit the 2026-12-01 law seed additions against official source pages."""

from __future__ import annotations

import html
import hashlib
import re
import sys
import urllib.request
import urllib.parse
from difflib import SequenceMatcher
from html.parser import HTMLParser
from pathlib import Path


SEED = Path(__file__).resolve().parents[1] / "law.sql"
ROW = re.compile(
    r"(?ms)^\('(?P<category>COMMON|ACC|AIR|PHM|TRV|PRF|DLV)', "
    r"'(?P<law_type>[^']+)', '(?P<law_name>[^']+)', "
    r"'(?P<provision>[^']+)', '(?P<version_label>[^']+)', "
    r"'(?P<effective_from>\d{4}-\d{2}-\d{2})', "
    r"'(?P<source_text>(?:[^']|'')*)', '(?P<source_url>https?[^']+)', "
    r"'(?P<verified_at>\d{4}-\d{2}-\d{2})'\)[,;]"
)


class VisibleText(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.parts: list[str] = []
        self.hidden = 0

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag in {"script", "style"}:
            self.hidden += 1
        elif tag in {"p", "div", "br", "li"}:
            self.parts.append(" ")

    def handle_endtag(self, tag: str) -> None:
        if tag in {"script", "style"}:
            self.hidden = max(0, self.hidden - 1)
        elif tag in {"p", "div", "li"}:
            self.parts.append(" ")

    def handle_data(self, data: str) -> None:
        if not self.hidden:
            self.parts.append(data)


class Paragraphs(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.depth = 0
        self.current: list[str] = []
        self.items: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag == "p":
            self.depth += 1
            if self.depth == 1:
                self.current = []

    def handle_endtag(self, tag: str) -> None:
        if tag == "p" and self.depth:
            self.depth -= 1
            if self.depth == 0:
                value = normalize("".join(self.current))
                if value:
                    self.items.append(value)

    def handle_data(self, data: str) -> None:
        if self.depth:
            self.current.append(data)


def normalize(value: str) -> str:
    return re.sub(r"\s+", " ", html.unescape(value)).strip()


def article_paragraphs(page: str, provision: str) -> list[str]:
    match = re.search(r"제(\d+)조(?:의(\d+))?", provision)
    if not match:
        return []
    article = f"제{match.group(1)}조"
    if match.group(2):
        article += f"의{match.group(2)}"
    parser = Paragraphs()
    parser.feed(page)
    start = next(
        (i for i, value in enumerate(parser.items) if value.startswith(article + "(")),
        None,
    )
    if start is None:
        return []
    end = len(parser.items)
    for i in range(start + 1, len(parser.items)):
        if re.match(r"제\d+조(?:의\d+)?\(", parser.items[i]):
            end = i
            break
    return parser.items[start:end]


def main() -> int:
    source = SEED.read_bytes().decode("utf-8-sig")
    start = source.index("-- 2026-12-01 추가:")
    end = source.index("SELECT category, COUNT(*) AS staged_rows", start)
    rows = [m.groupdict() for m in ROW.finditer(source[start:end])]
    if len(rows) != 37:
        raise RuntimeError(f"expected 37 additions, got {len(rows)}")

    if len(sys.argv) == 2 and sys.argv[1] == "--correct-reviewed":
        corrections = {
            8: "제62조(운송약관 등의 비치 등) ⑤ 항공운송사업자, 항공운송총대리점업자 및 여행업자는 제14조제1항 및 제2항의 운임 및 요금을 포함하여 대통령령으로 정하는 바에 따라 항공교통이용자가 실제로 부담하여야 하는 금액의 총액(이하 “항공운임 등 총액”이라 한다)을 쉽게 알 수 있도록 항공교통이용자에게 해당 정보를 제공하여야 한다. <개정 2017. 8. 9.>",
            12: "제2조(정의) 이 법에서 사용하는 용어의 뜻은 다음과 같다. <개정 2024. 1. 16.>\n1. “생활물류서비스”란 「물류정책기본법」 제2조제1항제1호에 따른 물류에 관한 활동으로서 소비자의 요청에 따라 소형ㆍ경량 위주의 화물을 집화, 포장, 보관, 분류 등의 과정을 거쳐 배송하는 서비스 및 이륜자동차를 이용하여 직접 배송하거나 정보통신망 등을 활용하여 이를 중개하는 서비스를 말한다.",
            14: "제5조(수하물 피해 발생 시 조치) ① 항공운송사업자등은 위탁수하물의 분실 또는 파손으로 인한 손해에 대하여는 그 손해의 원인이 된 사실이 항공기상에서 또는 위탁수하물이 항공운송사업자등의 관리 하에 있는 기간 중에 발생한 경우에만 책임을 진다. 다만, 그 손해가 위탁수하물의 고유한 결함, 특수한 성질 또는 숨은 하자로 인하여 발생한 경우에는 그 범위에서 책임을 지지 아니한다.",
            15: "제25조(항공운임 등 총액에 대한 정보 제공) ③ 항공운송총대리점업자 및 법 제61조제10항에 따른 여행업자(이하 “여행업자”라 한다)는 법 제62조제5항에 따라 항공교통이용자에게 항공권 또는 항공권이 포함되어 있는 여행상품을 표시ㆍ광고 또는 안내하는 경우에 항공운임 등 총액에 관한 정보를 제공하여야 한다. 다만, 항공운임 등 총액이 여행상품 가격에 포함된 경우에는 항공운임 등 총액에 관한 정보를 제공한 것으로 본다. <개정 2017. 11. 10., 2025. 7. 22.>",
            17: "[별표 4] 공중위생영업자가 준수하여야 하는 위생관리기준 등(제7조 관련) 1. 숙박업자 라. 그 밖의 준수사항 (1) 숙박영업자는 업소 내에 숙박업신고증을, 접객대에 숙박요금표를 각각 게시해야 하며, 게시된 숙박요금을 준수해야 한다. 이 경우 숙박업자가 「전자상거래 등에서의 소비자보호에 관한 법률」 제21조의2에 따른 온라인 인터페이스(이하 \"온라인 인터페이스\"라 한다)를 숙박업에 활용하는 경우에는 온라인 인터페이스에도 숙박요금표를 게시해야 하며, 게시된 숙박요금을 준수해야 한다.",
            18: "[별표 4] 공중위생영업자가 준수하여야 하는 위생관리기준 등(제7조 관련) 1. 숙박업자 라. 그 밖의 준수사항 (4) 건물의 일부를 대상으로 숙박업을 하는 경우에는 다음을 준수해야 한다. (가) 접객대, 로비, 입구 등에 건물의 일부를 대상으로 숙박업이 이루어지고 있다는 사실을 표시하고, 객실 입구에는 해당 객실의 운영책임자와 비상연락처를 표시해야 한다.",
            21: "제3조(관광사업의 종류) ①관광사업의 종류는 다음 각 호와 같다. <개정 2007. 7. 19., 2015. 2. 3., 2022. 9. 27., 2023. 8. 8., 2024. 2. 27.>\n1. 여행업 : 여행자 또는 운송시설ㆍ숙박시설, 그 밖에 여행에 딸리는 시설의 경영자 등을 위하여 그 시설 이용 알선이나 계약 체결의 대리, 여행에 관한 안내, 그 밖의 여행 편의를 제공하는 업",
            24: "제3조의3(입장권등의 부정구매 및 부정판매 방지 조치) 법 제4조의2제2항에서 “대통령령으로 정하는 필요한 조치”란 다음 각 호의 구분에 따른 조치를 말한다.\n1. 공연의 입장권ㆍ관람권 또는 할인권ㆍ교환권 등(이하 “입장권등”이라 한다)을 판매하거나 그 판매를 위탁받은 자(법 제4조의2제1항제1호에 따른 최초 판매자를 포함하며, 이하 “입장권등을 판매하는 자”라 한다): 다음 각 목의 조치\n가. 「정보통신망 이용촉진 및 정보보호 등에 관한 법률」 제2조제1항제1호에 따른 정보통신망(이하 “정보통신망”이라 한다)에서 입장권등을 판매하는 경우 입장권등을 구매하는 자에 대한 본인 확인을 할 것",
            36: "제33조(서비스약관) ① 생활물류서비스사업자는 생활물류서비스에 관한 약관(이하 “서비스약관”이라 한다)을 정하여 국토교통부장관에게 신고하여야 한다. 이를 변경하려는 때에도 또한 같다.",
            37: "제30조(서비스약관의 신고 등) ① 법 제33조제1항에 따른 생활물류서비스에 관한 약관(이하 “서비스약관”이라 한다)에는 다음 각 호의 사항이 포함되어야 한다.\n1. 사업의 종류\n2. 생활물류서비스사업자 및 소비자의 의무\n3. 운임의 청구에 관한 사항\n4. 운송장에 관한 사항\n5. 운송물의 인도 및 처분 등 취급에 관한 사항\n6. 손해배상 및 면책에 관한 사항",
        }
        raw = SEED.read_bytes()
        marker = "-- 2026-12-01 추가:".encode()
        original_hash = hashlib.sha256(raw[:raw.index(marker)]).digest()
        matches = list(ROW.finditer(source[start:end]))
        replacements = []
        for index, value in corrections.items():
            match = matches[index - 1]
            field_start, field_end = match.span("source_text")
            replacements.append((start + field_start, start + field_end, value.replace("'", "''")))
        revised = source
        for field_start, field_end, value in reversed(replacements):
            revised = revised[:field_start] + value + revised[field_end:]
        revised = revised.replace("'제4조제2항·제3항', '법률 제21397호', '2026-08-28'", "'제4조제2항·제3항', '법률 제21582호', '2026-10-29'", 1)
        revised = revised.replace("'제47조의3제2항', '법률 제21692호', '2026-11-27'", "'제47조의3제2항', '법률 제21692호', '2026-11-12'", 1)
        output = (b"\xef\xbb\xbf" if raw.startswith(b"\xef\xbb\xbf") else b"") + revised.encode("utf-8")
        if hashlib.sha256(output[:output.index(marker)]).digest() != original_hash:
            raise RuntimeError("the original 64-row prefix would change")
        SEED.write_bytes(output)
        print(f"corrected={len(corrections) + 1} original_prefix_sha256={original_hash.hex()}")
        return 0

    if len(sys.argv) == 3 and sys.argv[1] == "--dump":
        index = int(sys.argv[2])
        row = rows[index - 1]
        url = urllib.parse.quote(row["source_url"], safe=":/?&=%#")
        request = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
        with urllib.request.urlopen(request, timeout=25) as response:
            page = response.read().decode("utf-8", errors="replace")
        parser = Paragraphs()
        parser.feed(page)
        print(f"ROW {index} {row['provision']} {row['version_label']}")
        for position, paragraph in enumerate(parser.items):
            if re.search(r"제\d+조(?:의\d+)?\(", paragraph):
                print(f"{position:04d} {paragraph[:2000]}")
                for following in parser.items[position + 1 : position + 12]:
                    if re.match(r"제\d+조(?:의\d+)?\(", following):
                        break
                    print(f"     {following[:1000]}")
                break
        return 0

    if len(sys.argv) == 2 and sys.argv[1] == "--preview":
        for index, row in enumerate(rows, 1):
            url = urllib.parse.quote(row["source_url"], safe=":/?&=%#")
            if "flDownload.do" in url:
                print(f"{index:02d} PDF")
                continue
            try:
                request = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
                with urllib.request.urlopen(request, timeout=25) as response:
                    page = response.read().decode("utf-8", errors="replace")
                paragraphs = article_paragraphs(page, row["provision"])
                print(
                    f"{index:02d} article_paragraphs={len(paragraphs):2d} "
                    f"chars={sum(len(p) for p in paragraphs):5d} "
                    f"{row['provision']}",
                    flush=True,
                )
            except Exception as exc:
                print(f"{index:02d} ERROR {type(exc).__name__}: {exc}", flush=True)
        return 0

    if len(sys.argv) == 2 and sys.argv[1] == "--verify-static":
        checked = 0
        failures = []
        for index, row in enumerate(rows, 1):
            if "flDownload.do" in row["source_url"]:
                continue
            url = urllib.parse.quote(row["source_url"], safe=":/?&=%#")
            request = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(request, timeout=25) as response:
                page = response.read().decode("utf-8", errors="replace")
            paragraphs = article_paragraphs(page, row["provision"])
            if not paragraphs:
                continue
            checked += 1
            source_exact = "\n".join(paragraphs) == row["source_text"].replace("''", "'")
            visible = normalize(page)
            version_present = row["version_label"] in visible
            if not source_exact or not version_present:
                failures.append((index, source_exact, version_present))
        print(f"static_checked={checked} failures={failures}")
        return int(bool(failures))

    if len(sys.argv) == 2 and sys.argv[1] == "--verify-metadata":
        import json
        for index, row in enumerate(rows, 1):
            if "flDownload.do" in row["source_url"]:
                print(json.dumps({"row": index, "kind": "pdf"}))
                continue
            url = urllib.parse.quote(row["source_url"], safe=":/?&=%#")
            request = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(request, timeout=25) as response:
                page = response.read().decode("utf-8", errors="replace")
            parser = VisibleText()
            parser.feed(page)
            visible = normalize("".join(parser.parts))
            effective = row["effective_from"]
            y, m, d = map(int, effective.split("-"))
            date_pattern = rf"\[시행\s+{y}\.\s*0?{m}\.\s*0?{d}\.\]"
            print(f"{index:02d} article={bool(article_paragraphs(page, row['provision']))} "
                  f"name={row['law_name'] in visible} version={row['version_label'] in visible} "
                  f"effective={bool(re.search(date_pattern, visible))}", flush=True)
        return 0

    if len(sys.argv) == 2 and sys.argv[1] == "--rewrite-static":
        raw = SEED.read_bytes()
        marker = "-- 2026-12-01 추가:".encode("utf-8")
        prefix = raw[: raw.index(marker)]
        original_hash = hashlib.sha256(prefix).hexdigest()
        replacements: list[tuple[int, int, str]] = []
        for index, row_match in enumerate(ROW.finditer(source[start:end]), 1):
            row = row_match.groupdict()
            url = urllib.parse.quote(row["source_url"], safe=":/?&=%#")
            if "flDownload.do" in url:
                continue
            request = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(request, timeout=25) as response:
                page = response.read().decode("utf-8", errors="replace")
            paragraphs = article_paragraphs(page, row["provision"])
            if not paragraphs:
                continue
            exact_source = "\n".join(paragraphs).replace("'", "''")
            field_start, field_end = row_match.span("source_text")
            replacements.append((start + field_start, start + field_end, exact_source))
            print(f"{index:02d} replaced chars={len(exact_source)}", flush=True)
        rewritten = source
        for field_start, field_end, exact_source in reversed(replacements):
            rewritten = rewritten[:field_start] + exact_source + rewritten[field_end:]
        bom = b"\xef\xbb\xbf" if raw.startswith(b"\xef\xbb\xbf") else b""
        output = bom + rewritten.encode("utf-8")
        if hashlib.sha256(output[: output.index(marker)]).hexdigest() != original_hash:
            raise RuntimeError("the original 64-row prefix would change")
        SEED.write_bytes(output)
        print(f"replaced={len(replacements)} original_prefix_sha256={original_hash}")
        return 0

    failures = 0
    for index, row in enumerate(rows, 1):
        url = urllib.parse.quote(row["source_url"], safe=":/?&=%#")
        if "flDownload.do" in url:
            print(f"{index:02d} PDF     {row['category']} {row['provision']}", flush=True)
            continue
        try:
            request = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(request, timeout=25) as response:
                page = response.read().decode("utf-8", errors="replace")
            parser = VisibleText()
            parser.feed(page)
            visible = normalize("".join(parser.parts))
            excerpt = normalize(row["source_text"].replace("''", "'"))
            exact = excerpt in visible
            similarity = SequenceMatcher(None, excerpt, visible, autojunk=True).find_longest_match(
                0, len(excerpt), 0, len(visible)
            ).size / max(len(excerpt), 1)
            version_ok = row["version_label"] in visible
            date_ok = row["effective_from"].replace("-", ". ").lstrip("0")[:4] in visible
            print(
                f"{index:02d} {'EXACT' if exact else 'CHECK':5} "
                f"match={similarity:.2f} version={version_ok} date={date_ok} "
                f"{row['category']} {row['provision']}",
                flush=True,
            )
            if not exact or not version_ok:
                failures += 1
        except Exception as exc:
            failures += 1
            print(f"{index:02d} ERROR {type(exc).__name__}: {exc}", flush=True)
    print(f"rows={len(rows)} pages_needing_review={failures}")
    return 0 if failures == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
