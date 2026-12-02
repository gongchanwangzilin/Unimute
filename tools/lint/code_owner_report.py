#!/usr/bin/env python3
"""Code-ownership consistency report: one code, three tables, do they agree?

A refusal code's owner is decided in three separate places today:

* ``failure/CodeLabels.java`` — the player-facing label, which also states an ``Owner``
  (``LOADER_DEBT`` / ``LOADER_DEFECT`` / ``MOD_DEFECT`` / ``MOD_CONFLICT`` / ``ENVIRONMENT`` /
  ``OBSERVATION``);
* ``failure/AttributionTable.java`` — the debt a code is tallied under
  (``OUR_DEBT`` / ``MOD_DEFECT`` / ``MOD_CONFLICT``);
* ``failure/CapabilityGapCodes.java`` — whether a code counts as *unfinished work of ours*
  (bucket ``CAPABILITY_GAP``) or as *something we got wrong* (``LOADER_SELF_DEFECT``).

Three tables answering one question is the defect this report measures: the same code can be labelled
one side of the blame line and tallied on the other, and no single file shows that.

**Scope.** ``CodeLabels`` covers exactly two vocabularies — ``Refusals.*`` and the
``CapabilityGapCodes.Code`` enum. Those are the codes that decide a load's outcome, so they are the
report's scope. ``HostCodes`` / ``LedgerCodes`` / ``EventCodes`` are other vocabularies (the launch
summary and the event ledger read them, not the refusal line); their counts are printed as
*out of scope*, never silently dropped. A reference is resolved by its qualifier, not by its bare
name, because the same name exists in more than one vocabulary — ``LedgerCodes.ARG_TRANSFORM_UNIMPLEMENTED``
is not the capability-gap code of that name, and treating it as one produces a row that is not true.

It reports only. Nothing here is a gate, on purpose: the first list this produces is mostly history,
and a gate that blocks on history blocks everybody. Get the list to zero, then talk about gates.

Known blind spots, stated so the next reader does not re-report them:

* a test that asserts a *bucket count* instead of a code does not appear as evidence here —
  ``RefusalTallyEvidenceTest`` proves the access-widener path lands in ``CAPABILITY_GAP`` without
  ever naming the code, so class 2 still lists that code. That is a limit of a text-level report,
  not a missing test;
* the same code name in two vocabularies is resolved by its qualifier; a bare, unqualified mention
  of an ambiguous name is not counted anywhere rather than guessed;
* coverage-dependent codes (``MIXIN_TARGET_*_UNRESOLVED`` and their counters) change side at
  runtime by evidence; this report shows the static default and says so in the row.

Rows come in five classes, each traceable to ``file:line`` and the source line itself:

1. **side disagreement** — a code whose label puts the blame on one side while the tally puts it on
   the other, or a code that one table has and the other does not;
1b. **gap registration** — labelled as our *unfinished* work (``LOADER_DEBT``) but absent from
   ``CapabilityGapCodes``, so the tally files it under ``LOADER_SELF_DEFECT`` ("we did it wrong")
   instead of ``CAPABILITY_GAP`` ("we have not done it yet");
1c. **unlabelled output** — a refusal-scope code with an output point and no label. Reaching a
   refusal line with it throws in ``CodeLabels.require``; a code emitted only into a gap summary
   never gets there, so for those the defect is "no player-facing text", not "will crash";
2. **output without evidence** — named from ``src/main`` but never from ``src/test``: a decision no
   test has ever asserted;
3. **evidence without output** — a test asserts a code that ``src/main`` cannot produce.

Usage::

    python tools/lint/code_owner_report.py                # the whole report
    python tools/lint/code_owner_report.py --class 1b     # one class of row (repeatable)
    python tools/lint/code_owner_report.py --json

Exit codes: 0 the report ran (rows or not), 2 the report itself could not read a table — a report
that cannot parse its own inputs must never print "0 inconsistencies".
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Set, Tuple

FAILURE_DIR = Path("src/main/java/dev/unimute/failure")
PRODUCTION_DIR = Path("src/main/java")
TEST_DIR = Path("src/test/java")

CODE_LABELS = FAILURE_DIR / "CodeLabels.java"
ATTRIBUTION = FAILURE_DIR / "AttributionTable.java"
GAP_CODES = FAILURE_DIR / "CapabilityGapCodes.java"

# Files that *decide* ownership rather than emit a code: a reference inside them is a decision, not
# an output point, so they never count as production evidence.
REGISTRY_FILES = {
    CODE_LABELS,
    ATTRIBUTION,
    GAP_CODES,
    FAILURE_DIR / "Refusals.java",
    FAILURE_DIR / "HostCodes.java",
    FAILURE_DIR / "LedgerCodes.java",
    FAILURE_DIR / "EventCodes.java",
    FAILURE_DIR / "FailureKind.java",
}

# Vocabulary qualifier -> family. `Code.X` is how CapabilityGapCodes' own enum is used elsewhere.
QUALIFIER_FAMILY = {
    "Refusals": "Refusals",
    "HostCodes": "HostCodes",
    "LedgerCodes": "LedgerCodes",
    "EventCodes": "EventCodes",
    "CapabilityGapCodes": "CapabilityGapCodes",
    "CapabilityGapCodes.Code": "CapabilityGapCodes",
    "Code": "CapabilityGapCodes",
}

REFUSAL_SCOPE = {"Refusals", "CapabilityGapCodes"}

CONSTANT = re.compile(r'public\s+static\s+final\s+String\s+([A-Z][A-Z0-9_]*)\s*=\s*"([^"]*)"')
ENUM_CONSTANT = re.compile(r"^\s{8}([A-Z][A-Z0-9_]{2,})\s*(?:\(|,|;|$)")
LABEL_CALL = re.compile(r"new\s+Label\(")
OWNER = re.compile(r"Owner\.([A-Z_]+)")
ATTRIBUTION_PUT = re.compile(r"table\.put\(\s*([A-Za-z_.]+)\s*,\s*Debt\.([A-Z_]+)\s*\)")
# The lookbehind keeps `InjectionRejectionCode.SOMETHING` from reading as `Code.SOMETHING`: a
# vocabulary suffix that merely ends in "Code" is not the CapabilityGapCodes enum.
REF = re.compile(
    r"(?<![\w.])(?:(Refusals|HostCodes|LedgerCodes|EventCodes|CapabilityGapCodes)(?:\.Code)?|(Code))"
    r"\.([A-Z][A-Z0-9_]{2,})"
)

# Which side of the blame line each vocabulary puts a code on.
OUR_SIDE_OWNERS = {"LOADER_DEBT", "LOADER_DEFECT"}
THEIR_SIDE_OWNERS = {"MOD_DEFECT", "MOD_CONFLICT"}
SIDELESS_OWNERS = {"ENVIRONMENT", "OBSERVATION"}
OUR_SIDE_BUCKETS = {"CAPABILITY_GAP", "LOADER_SELF_DEFECT", "LOADER_DEFECT"}
THEIR_SIDE_BUCKETS = {"MOD_DEFECT", "MOD_CONFLICT"}


class ReportError(Exception):
    """The report could not read one of its own inputs. Never reported as 'no inconsistencies'."""


@dataclass(frozen=True)
class Site:
    path: str
    line: int
    text: str

    def render(self) -> str:
        return f"{self.path}:{self.line}  {self.text}"


@dataclass
class Code:
    """One declared code, identified by vocabulary and name."""

    family: str
    name: str
    declared_at: Optional[Site] = None
    label_owner: str = ""
    label_at: Optional[Site] = None
    debt: str = ""
    debt_at: Optional[Site] = None
    debt_is_default: bool = False
    capability_gap: bool = False
    gap_at: Optional[Site] = None
    production: List[Site] = field(default_factory=list)
    tests: List[Site] = field(default_factory=list)

    @property
    def key(self) -> Tuple[str, str]:
        return self.family, self.name

    @property
    def in_scope(self) -> bool:
        return self.family in REFUSAL_SCOPE

    @property
    def bucket(self) -> str:
        """The bucket ``RefusalTally.bucketOf`` files this code under, decided statically."""
        if self.capability_gap:
            return "CAPABILITY_GAP"
        if self.debt == "OUR_DEBT":
            return "LOADER_SELF_DEFECT"
        if self.debt in ("MOD_DEFECT", "MOD_CONFLICT"):
            return self.debt
        return ""


def read_lines(path: Path) -> List[str]:
    try:
        return path.read_text(encoding="utf-8").splitlines()
    except OSError as error:
        raise ReportError(f"{path}: cannot read ({error})") from error


def site_of(path: Path, lines: Sequence[str], line: int) -> Site:
    text = lines[line - 1].strip() if 0 < line <= len(lines) else ""
    return Site(path.as_posix(), line, text)


def code_view(lines: Sequence[str]) -> List[str]:
    """The source with javadoc/line comments blanked, so declaration scans cannot match prose."""
    view: List[str] = []
    in_block = False
    for text in lines:
        stripped = text.strip()
        if in_block:
            if "*/" in stripped:
                in_block = False
            view.append("")
            continue
        if stripped.startswith("/*"):
            if "*/" not in stripped:
                in_block = True
            view.append("")
            continue
        view.append("" if stripped.startswith("//") else text)
    return view


def parse_constants() -> Dict[Tuple[str, str], Code]:
    """Every declared code across the failure vocabularies, keyed by (family, name)."""
    codes: Dict[Tuple[str, str], Code] = {}
    for path in sorted(FAILURE_DIR.glob("*.java")):
        lines = read_lines(path)
        family = path.stem
        for number, text in enumerate(code_view(lines), start=1):
            match = CONSTANT.search(text)
            if match is None:
                continue
            name = match.group(1)
            codes.setdefault(
                (family, name),
                Code(family=family, name=name, declared_at=site_of(path, lines, number)),
            )
    gap_lines = read_lines(GAP_CODES)
    in_enum = False
    for number, text in enumerate(code_view(gap_lines), start=1):
        stripped = text.strip()
        if stripped.startswith("public enum Code"):
            in_enum = True
            continue
        if not in_enum:
            continue
        if stripped.startswith("}") or stripped.startswith("public "):
            in_enum = False
            continue
        match = ENUM_CONSTANT.match(text)
        if match is None:
            continue
        name = match.group(1)
        codes.setdefault(
            ("CapabilityGapCodes", name),
            Code(
                family="CapabilityGapCodes",
                name=name,
                declared_at=site_of(GAP_CODES, gap_lines, number),
            ),
        )
    if not codes:
        raise ReportError(
            f"{FAILURE_DIR}: parsed 0 codes — the declaration shape changed, the report is blind"
        )
    return codes


def parse_capability_gaps() -> Tuple[Set[str], Set[str]]:
    """(registered capability-gap codes, codes explicitly excluded from that set)."""
    lines = read_lines(GAP_CODES)
    view = code_view(lines)
    registered: Set[str] = set()
    excluded: Set[str] = set()
    mode = ""
    pending = ""
    for text in view:
        stripped = text.strip()
        # The declaration and its `List.of(` / `Set.of(` usually sit on separate lines.
        if "REGISTERED" in stripped:
            pending = "registered"
        elif "NOT_A_CAPABILITY_GAP" in stripped:
            pending = "excluded"
        if pending and not mode and ("List.of(" in stripped or "Set.of(" in stripped):
            mode, pending = pending, ""
            continue
        if not mode:
            continue
        for match in REF.finditer(text):
            name = match.group(3)
            (registered if mode == "registered" else excluded).add(name)
        if stripped.endswith(");"):
            mode = ""
    if not registered:
        raise ReportError(
            f"{GAP_CODES}: parsed 0 registered capability gaps — the registration shape changed"
        )
    return registered, excluded


def parse_attribution(codes: Dict[Tuple[str, str], Code], registered: Set[str], excluded: Set[str]) -> None:
    """Fill each code's debt from AttributionTable, including its two derived defaults."""
    for name in registered:
        code = codes.get(("CapabilityGapCodes", name))
        if code is not None:
            code.debt, code.debt_is_default = "OUR_DEBT", True
    for name in excluded:
        code = codes.get(("CapabilityGapCodes", name))
        if code is not None:
            code.debt, code.debt_is_default = "MOD_DEFECT", True

    text = ATTRIBUTION.read_text(encoding="utf-8")
    lines = text.splitlines()
    overrides = 0
    for match in ATTRIBUTION_PUT.finditer(text):
        ref, debt = match.group(1), match.group(2)
        # `table.put(code, OUR_DEBT)` inside a loop over CapabilityGapCodes is the derived default
        # already modelled above; a loop variable is not a code name.
        if not ref.split(".")[-1][:1].isupper():
            continue
        family, name = resolve(ref, codes)
        if family is None:
            raise ReportError(f"{ATTRIBUTION}: attribution row '{ref}' names a code that is not declared")
        codes[(family, name)].debt = debt
        codes[(family, name)].debt_at = site_of(ATTRIBUTION, lines, text.count("\n", 0, match.start()) + 1)
        codes[(family, name)].debt_is_default = False
        overrides += 1
    if overrides == 0:
        raise ReportError(f"{ATTRIBUTION}: parsed 0 attribution rows — the table shape changed")


def resolve(ref: str, codes: Dict[Tuple[str, str], Code]) -> Tuple[Optional[str], Optional[str]]:
    """Resolve a written reference (`Refusals.X`, `Code.X`, `X`) to (family, name).

    The qualifier decides the vocabulary. A bare name is resolved only when exactly one vocabulary
    declares it; when two do, the reference is ambiguous and the caller says so instead of guessing —
    the same name in two vocabularies is exactly how this report produced a false row once.
    """
    parts = ref.split(".")
    if len(parts) >= 2:
        qualifier = ".".join(parts[:-1])
        family = QUALIFIER_FAMILY.get(qualifier)
        name = parts[-1]
        if family and (family, name) in codes:
            return family, name
        return None, None
    name = parts[0]
    families = [family for (family, declared) in codes if declared == name]
    if len(families) == 1:
        return families[0], name
    return None, None


def parse_labels(codes: Dict[Tuple[str, str], Code]) -> int:
    """Fill each code's label owner from CodeLabels.table()."""
    text = CODE_LABELS.read_text(encoding="utf-8")
    lines = text.splitlines()
    parsed = 0
    for match in LABEL_CALL.finditer(text):
        window = text[match.start() : match.start() + 400]
        owner_match = OWNER.search(window)
        ref_match = REF.search(window[window.find("(") + 1 :])
        if owner_match is None or ref_match is None:
            continue
        qualifier = ref_match.group(1) or ref_match.group(2) or ""
        family = QUALIFIER_FAMILY.get(qualifier)
        name = ref_match.group(3)
        if family is None or (family, name) not in codes:
            continue
        code = codes[(family, name)]
        code.label_owner = owner_match.group(1)
        code.label_at = site_of(CODE_LABELS, lines, text.count("\n", 0, match.start()) + 1)
        parsed += 1
    if parsed == 0:
        raise ReportError(f"{CODE_LABELS}: parsed 0 labels — the label shape changed")
    return parsed


def collect_references(codes: Dict[Tuple[str, str], Code]) -> int:
    """Every place production code and tests name one of these codes. Returns ambiguity count."""
    ambiguous = 0
    for root, bucket in ((PRODUCTION_DIR, "production"), (TEST_DIR, "tests")):
        if not root.is_dir():
            raise ReportError(
                f"{root}: missing — the report cannot tell 'no output point' from 'no source tree'"
            )
        for path in sorted(root.rglob("*.java")):
            if path in REGISTRY_FILES:
                continue
            lines = read_lines(path)
            for number, text in enumerate(code_view(lines), start=1):
                for match in REF.finditer(text):
                    qualifier = match.group(1) or match.group(2) or ""
                    family = QUALIFIER_FAMILY.get(qualifier)
                    name = match.group(3)
                    if family is None or (family, name) not in codes:
                        continue
                    code = codes[(family, name)]
                    site = site_of(path, lines, number)
                    (code.production if bucket == "production" else code.tests).append(site)
    return ambiguous


def side_of_owner(owner: str) -> str:
    if owner in OUR_SIDE_OWNERS:
        return "ours"
    if owner in THEIR_SIDE_OWNERS:
        return "theirs"
    if owner in SIDELESS_OWNERS:
        return "neither"
    return ""


def side_of_bucket(bucket: str) -> str:
    if bucket in OUR_SIDE_BUCKETS:
        return "ours"
    if bucket in THEIR_SIDE_BUCKETS:
        return "theirs"
    return ""


def row(code: Code, kind: str, reason: str) -> dict:
    return {
        "class": kind,
        "code": f"{code.family}.{code.name}",
        "owner": code.label_owner,
        "bucket": code.bucket,
        "debt": code.debt,
        "capabilityGap": code.capability_gap,
        "reason": reason,
        "labelAt": code.label_at.render() if code.label_at else "",
        "debtAt": code.debt_at.render() if code.debt_at else ("(derived default)" if code.debt_is_default else ""),
        "declaredAt": code.declared_at.render() if code.declared_at else "",
        "production": [site.render() for site in code.production[:6]],
        "tests": [site.render() for site in code.tests[:6]],
        "productionCount": len(code.production),
        "testCount": len(code.tests),
    }


def rows_side_disagreement(codes: Iterable[Code]) -> List[dict]:
    rows: List[dict] = []
    for code in codes:
        if not code.label_owner or not code.bucket:
            continue
        label_side = side_of_owner(code.label_owner)
        bucket_side = side_of_bucket(code.bucket)
        if not label_side or not bucket_side or label_side == bucket_side:
            continue
        if label_side == "neither":
            reason = (
                f"标签声明 {code.label_owner}（既不是谁的债，也不影响加载），但归因表把它记进 "
                f"{code.bucket} 桶——无归属的码不许被塞进债栏"
            )
        else:
            reason = (
                f"标签把这场失败算在{'我们' if label_side == 'ours' else '模组'}这一侧"
                f"（{code.label_owner}），统计却把它记进 {code.bucket}"
                f"（{'我们' if bucket_side == 'ours' else '模组'}这一侧）"
            )
        rows.append(row(code, "1", reason))
    return rows


def rows_gap_registration(codes: Iterable[Code]) -> List[dict]:
    """Label says 'our unfinished work', tally says 'we did it wrong' — the accessWidener shape."""
    rows: List[dict] = []
    for code in codes:
        if code.family != "CapabilityGapCodes":
            continue
        if code.label_owner != "LOADER_DEBT" or code.capability_gap:
            continue
        lands = code.bucket or "按 kind 运行时决定"
        rows.append(
            row(
                code,
                "1b",
                "标签写的是我方尚未做到的债（LOADER_DEBT），但它不在 CapabilityGapCodes 的登记表里，"
                f"于是桶不会是 CAPABILITY_GAP（「我们还没做」），而是 {lands}",
            )
        )
    return rows


def rows_output_without_label(codes: Iterable[Code]) -> List[dict]:
    """An emitted refusal code with no label: `CodeLabels.require` throws on its first emission."""
    return [
        row(code, "1c", "拒绝码有产出点，但 CodeLabels 里没有登记——第一次产出时 require() 会抛")
        for code in codes
        if code.in_scope and code.production and not code.label_owner
    ]


def rows_output_without_evidence(codes: Iterable[Code]) -> List[dict]:
    rows = [
        row(code, "2", f"产品里有 {len(code.production)} 个产出点，src/test 里没有一处断言过它")
        for code in codes
        if code.in_scope and code.production and not code.tests
    ]
    return sorted(rows, key=lambda item: -item["productionCount"])


def rows_evidence_without_output(codes: Iterable[Code]) -> List[dict]:
    rows: List[dict] = []
    for code in codes:
        if not (code.in_scope and code.tests and not code.production):
            continue
        table_only = all(
            "AttributionTable.of(" in site.text or "CodeLabels.require(" in site.text
            for site in code.tests
        )
        reason = f"src/test 里 {len(code.tests)} 处断言过它，src/main 里没有可产出它的地方"
        if table_only:
            reason += "（这些断言都在表自证用例里——它们证明表对不对，不证明产品会产出这个码）"
        rows.append(row(code, "3", reason))
    return rows


CLASSES = (
    ("1", "归属两侧不一致", rows_side_disagreement),
    ("1b", "缺口口径不一致", rows_gap_registration),
    ("1c", "产出点没有标签", rows_output_without_label),
    ("2", "有产出无证据", rows_output_without_evidence),
    ("3", "有证据无产出", rows_evidence_without_output),
)


def build_report() -> Tuple[Dict[str, List[dict]], dict]:
    codes = parse_constants()
    registered, excluded = parse_capability_gaps()
    parse_attribution(codes, registered, excluded)
    labels = parse_labels(codes)
    for name in registered:
        if name in excluded:
            # Declared in the gap enum but explicitly excluded from the gap set: not a capability gap.
            continue
        code = codes.get(("CapabilityGapCodes", name))
        if code is not None:
            code.capability_gap = True
            code.gap_at = code.declared_at
    collect_references(codes)

    ordered = [codes[key] for key in sorted(codes)]
    families: Dict[str, int] = {}
    for code in ordered:
        families[code.family] = families.get(code.family, 0) + 1
    stats = {
        "codes": len(codes),
        "families": dict(sorted(families.items())),
        "inScope": sum(1 for code in ordered if code.in_scope),
        "labels": labels,
        "registeredGaps": len(registered),
        "excludedGaps": len(excluded),
        "withProduction": sum(1 for code in ordered if code.production),
        "withTests": sum(1 for code in ordered if code.tests),
        "unlabelledInScope": sum(1 for code in ordered if code.in_scope and not code.label_owner),
        "unattributed": sum(1 for code in ordered if not code.debt),
    }
    classes = {name: rows(ordered) for name, _title, rows in CLASSES}
    return classes, stats


def render(rows: Sequence[dict], title: str) -> List[str]:
    if not rows:
        return [f"{title}: 无（这一类目前不存在）"]
    out = [f"{title}: {len(rows)} 条"]
    for item in rows:
        out.append("")
        out.append(
            f"  [{item['class']}] {item['code']}  "
            f"(owner={item['owner'] or '<未登记>'} bucket={item['bucket'] or '<按 kind>'})"
        )
        out.append(f"    为什么: {item['reason']}")
        for key in ("labelAt", "debtAt", "declaredAt"):
            if item[key]:
                out.append(f"    {key}: {item[key]}")
        for site in item["production"]:
            out.append(f"    产出: {site}")
        for site in item["tests"]:
            out.append(f"    断言: {site}")
        if item["productionCount"] > 6 or item["testCount"] > 6:
            out.append(
                f"    （共 {item['productionCount']} 个产出点 / {item['testCount']} 处断言，只列前 6 条）"
            )
    return out


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="码的 owner 一致性报告（只报不拦）")
    parser.add_argument("--json", action="store_true", help="machine-readable output")
    parser.add_argument(
        "--class",
        dest="classes",
        action="append",
        choices=[name for name, _title, _rows in CLASSES],
        help="only this class of row (repeatable)",
    )
    args = parser.parse_args(argv)

    try:
        classes, stats = build_report()
    except ReportError as error:
        print(f"REPORT ERROR: {error}", file=sys.stderr)
        print("REPORT ERROR: refusing to print an empty report over unreadable tables", file=sys.stderr)
        return 2

    selected = args.classes or [name for name, _title, _rows in CLASSES]
    if args.json:
        print(
            json.dumps(
                {
                    "stats": stats,
                    "classes": {name: classes[name] for name in selected},
                },
                ensure_ascii=False,
                indent=2,
            )
        )
        return 0

    print(
        f"码表: {stats['codes']} 条声明码（其中拒绝作用域 {stats['inScope']} 条：Refusals + CapabilityGapCodes）；"
        f"标签 {stats['labels']} 条；缺口登记 {stats['registeredGaps']} 条"
        f"（其中 {stats['excludedGaps']} 条声明为「不是缺口」）；"
        f"有产出点 {stats['withProduction']} 条；有测试断言 {stats['withTests']} 条；"
        f"作用域内未登记标签 {stats['unlabelledInScope']} 条；无归因 {stats['unattributed']} 条"
    )
    print(
        "作用域外（另一套词表，由启动摘要与事件台账读，不在本报告范围）: "
        + ", ".join(
            f"{family} {count}"
            for family, count in stats["families"].items()
            if family not in REFUSAL_SCOPE
        )
    )
    print("本报告只报不拦：不接进 CI，退出码恒为 0（除解析失败）。")
    for name, title, _rows in CLASSES:
        if name not in selected:
            continue
        print("")
        for line in render(classes[name], f"类 {name}（{title}）"):
            print(line)
    total = sum(len(classes[name]) for name in selected)
    print("")
    print(f"合计 {total} 条不一致（类 {', '.join(selected)}）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
