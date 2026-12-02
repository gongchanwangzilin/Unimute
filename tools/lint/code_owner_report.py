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

Before the classes, one section answers the question a reader asks first: **will it throw?** A missing
label only crashes where something looks the label up, and exactly one place does that —
``RefusalLine.format`` calls ``CodeLabels.require``, which throws on an unregistered code. A code
reaches it when a ``LoadRefusal`` carries it, and every ``LoadRefusal`` is built from a ``Refusals``
constant; a ``CapabilityGapCodes`` code travels in a ``CapabilityGap`` whose renderer is the
non-throwing ``RefusalLine.fields()``. The section therefore splits the unlabelled codes into
「会抛异常」(carried by a refusal record, with the ``CodeLabels.require`` line that throws) and
「只缺文案」(printed as text, so the defect is missing player-facing words). It also prints how many
``RefusalLine.format`` call sites exist today, because a throw point nobody calls is latent, not live —
and it refuses to print a verdict if a gap code ever appears inside a refusal-record constructor,
since that would break the criterion above.

Usage::

    python tools/lint/code_owner_report.py                # the whole report
    python tools/lint/code_owner_report.py --class 1b     # one class of row (repeatable)
    python tools/lint/code_owner_report.py --json
    python tools/lint/code_owner_report.py --self-test   # prove the 会抛异常 criterion fires both ways

Exit codes: 0 the report ran (rows or not), 2 the report itself could not read a table — a report
that cannot parse its own inputs must never print "0 inconsistencies".

``--self-test`` runs the same criterion against synthetic trees (a gap code printed as text, the same
gap code inside a refusal record, a refusal code inside a refusal record, a tree with no test source)
and exits 1 when any case disagrees — so "the criterion still holds" is something the repo can check,
not something the last reader of this file has to believe. A case that cannot run because the tables
no longer offer an unlabelled code of that family is printed as ``SKIP`` with its reason, never as a
pass.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import sys
import tempfile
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

# Where a missing label turns into a crash. `RefusalLine.format` is the only thing that calls
# `CodeLabels.require`, and that call throws on an unregistered code. Whether a given code can reach
# it is decided by *what carries the code*: a refusal record (`LoadRefusal`, built through
# `Refusals.refuse`) is what the formatter renders, while a gap code is only concatenated into
# summary text next to the non-throwing `RefusalLine.fields()`. A row therefore carries two risks:
# `throw` (no label + carried by a refusal record) and `text` (no label, but printed, never looked up).
THROWING_LABEL_LOOKUP = re.compile(r"CodeLabels\.require(?:Speakable)?\(")
THROWING_FORMATTER = re.compile(r"RefusalLine\.format\(")
TEXT_ONLY_RENDERER = re.compile(r"RefusalLine\.(?:fields|head)\(")
REFUSAL_RECORD = re.compile(
    r"new\s+LoadRefusal\(|Refusals\.refuse\(|FailureClassifier\.Draft\(|new\s+Draft\("
)
# How far above a production site to look for the record that carries the code. Every refusal here
# is built inline (`Refusals.refuse(new Draft(CODE, …))`), so the constructor and the code share a
# short block; the window is wide enough for the argument list, narrow enough to stay on one method.
RECORD_WINDOW_BACK = 18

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
    throw_risk: str = ""
    throws_at: List[Site] = field(default_factory=list)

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


def scan_consumers() -> Dict[str, List[Site]]:
    """Where a code is looked up (and would throw) versus where it is merely printed as text."""
    found: Dict[str, List[Site]] = {"require": [], "format": [], "text": []}
    for path in sorted(PRODUCTION_DIR.rglob("*.java")):
        lines = read_lines(path)
        for number, text in enumerate(code_view(lines), start=1):
            if THROWING_LABEL_LOOKUP.search(text):
                found["require"].append(site_of(path, lines, number))
            if THROWING_FORMATTER.search(text):
                found["format"].append(site_of(path, lines, number))
            if TEXT_ONLY_RENDERER.search(text):
                found["text"].append(site_of(path, lines, number))
    if not found["require"]:
        raise ReportError(
            "CodeLabels.require: no call site in src/main — the report cannot tell which "
            "unlabelled codes would throw"
        )
    return found


def mark_throw_risk(codes: Iterable[Code], consumers: Dict[str, List[Site]]) -> None:
    """Tag every unlabelled code with what a missing label does to it: throw, or lose its text.

    The criterion is the vocabulary the code comes from, because that decides its carrier: every
    ``LoadRefusal`` is built from a ``Refusals`` constant and is what ``RefusalLine.format``
    renders, so ``require`` throws on it; a gap code travels in a ``CapabilityGap`` whose only
    renderer is the non-throwing ``RefusalLine.fields()``. The claim is checked, not assumed — a
    gap code emitted inside a refusal-record constructor contradicts it, and the report then
    refuses to classify instead of quietly printing the wrong risk.
    """
    lines_of: Dict[Path, List[str]] = {}

    def window_of(site: Site) -> str:
        path = Path(site.path)
        if path not in lines_of:
            lines_of[path] = read_lines(path)
        lines = lines_of[path]
        return "\n".join(lines[max(0, site.line - 1 - RECORD_WINDOW_BACK) : site.line])

    for code in codes:
        if not (code.in_scope and code.production and not code.label_owner):
            continue
        carried = [site for site in code.production if REFUSAL_RECORD.search(window_of(site))]
        if code.family == "Refusals":
            code.throw_risk = "throw"
            code.throws_at = list(consumers["require"])
            continue
        if carried:
            raise ReportError(
                f"{code.family}.{code.name}: 缺口码落在拒绝记录构造点内（{carried[0].render()}）——"
                "「缺口码只拼文字、不经过 require」这条口径被打破，本报告的会抛判定需要重算"
            )
        code.throw_risk = "text"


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
        "risk": code.throw_risk,
        "throwsAt": [site.render() for site in code.throws_at],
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
    rows: List[dict] = []
    for code in codes:
        if not (code.in_scope and code.production and not code.label_owner):
            continue
        if code.throw_risk == "throw":
            reason = (
                "拒绝码有产出点，但 CodeLabels 里没有登记——它由拒绝记录（LoadRefusal）承载，"
                "记录一交给 RefusalLine.format 渲染，CodeLabels.require 就会抛"
            )
        else:
            reason = (
                "拒绝码有产出点，但 CodeLabels 里没有登记——它只被拼进文字（缺口摘要/启动日志），"
                "不经过 CodeLabels.require；缺标签的后果是那行没有归属与人话，不会抛"
            )
        rows.append(row(code, "1c", reason))
    return sorted(rows, key=lambda item: (item["risk"] != "throw", item["code"]))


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
    consumers = scan_consumers()
    mark_throw_risk(codes.values(), consumers)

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
        "consumers": {key: [site.render() for site in sites] for key, sites in consumers.items()},
        "throwingUnlabelled": sum(1 for code in ordered if code.throw_risk == "throw"),
        "textOnlyUnlabelled": sum(1 for code in ordered if code.throw_risk and code.throw_risk != "throw"),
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
        if item["risk"]:
            out.append(f"    风险: {'会抛异常' if item['risk'] == 'throw' else '只缺文案'}")
            for site in item["throwsAt"]:
                out.append(f"    抛点: {site}")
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


def render_throw_section(rows: Sequence[dict], consumers: Dict[str, List[str]]) -> List[str]:
    """The unlabelled codes split by what a missing label actually does to them."""
    if not rows:
        return ["会抛异常: 无（没有缺标签的产出码，这一类目前不存在）"]
    throw = [item for item in rows if item["risk"] == "throw"]
    text = [item for item in rows if item["risk"] != "throw"]
    out = [f"会抛异常（缺登记 + 经拒绝记录渲染）: {len(throw)} 条"]
    if throw:
        for site in consumers["require"]:
            out.append(f"  抛点: {site}")
        wired = len(consumers["format"])
        if wired:
            note = f"RefusalLine.format 仓内已被调用 {wired} 处——第一次产出这条码就会抛"
        else:
            note = "RefusalLine.format 仓内调用点 0 处——现在还不抛，谁把记录接上格式化器，第一次产出即抛"
        out.append(f"  接线: {note}")
        out.append(f"  只拼文字、不抛的那条渲染路径: {len(consumers['text'])} 处 RefusalLine.fields()/head()")
        for item in throw:
            out.append("")
            out.append(f"  {item['code']}  (declaredAt={item['declaredAt'] or '<未找到声明>'})")
            for site in item["production"]:
                out.append(f"    产出: {site}")
    out.append("")
    out.append(f"只缺文案（缺登记，但只被拼进文字，不经过 CodeLabels.require）: {len(text)} 条")
    for item in text:
        out.append("")
        out.append(f"  {item['code']}  (declaredAt={item['declaredAt'] or '<未找到声明>'})")
        for site in item["production"]:
            out.append(f"    产出: {site}")
    return out


def render_wiring_note(consumers: Dict[str, List[str]]) -> str:
    """The premise a reader needs before the word 「会抛异常」: is the throw point wired yet?"""
    wired = len(consumers["format"])
    if wired:
        return (
            f"抛点前提: 「会抛异常」= 记录一交给 RefusalLine.format 就抛；format 仓内已被调用 {wired} 处，"
            "所以这是今天就会发生的事"
        )
    return (
        "抛点前提: 「会抛异常」= 一旦 RefusalLine.format 接线就抛，不是今天就炸——format 仓内调用点 0 处，"
        "产品现在走 head() + fields() 那条不抛的路"
    )


class SelfTestFailure(Exception):
    """A self-test case disagreed with the criterion it exists to prove."""


def _temp_tree(root: Path, name: str, emitter: Optional[str], with_tests: bool = True) -> Path:
    """A throwaway tree holding the real failure tables plus one synthetic emitter."""
    tree = root / name
    failure = tree / "src/main/java/dev/unimute/failure"
    failure.mkdir(parents=True)
    for source in FAILURE_DIR.glob("*.java"):
        shutil.copy(source, failure / source.name)
    host = tree / "src/main/java/dev/unimute/host"
    host.mkdir(parents=True)
    if emitter is not None:
        (host / "Emitter.java").write_text(emitter, encoding="utf-8")
    if with_tests:
        (tree / "src/test/java").mkdir(parents=True)
    return tree


def _report_in(tree: Path) -> Tuple[Optional[Dict[str, List[dict]]], Optional[str]]:
    """Run the report against ``tree``: its classes on success, the refusal reason otherwise."""
    previous = Path.cwd()
    os.chdir(tree)
    try:
        classes, _stats = build_report()
        return classes, None
    except ReportError as error:
        return None, str(error)
    finally:
        os.chdir(previous)


def _risk_of(classes: Dict[str, List[dict]], name: str) -> str:
    for item in classes["1c"]:
        if item["code"] == name:
            return item["risk"]
    raise SelfTestFailure(f"{name}: 在临时树里没有出现在类 1c，判据根本没有跑到它身上")


def self_test() -> int:
    """Prove the throw-risk criterion fires both ways, on trees built for exactly that.

    Three of these cases exist because the criterion is a claim about carriers, and a claim no test
    can falsify is the thing this whole report is about: a gap code printed as text must classify as
    「只缺文案」, the same gap code inside a refusal record must stop the report instead of being
    silently filed as text, and a refusal-vocabulary code must classify as 「会抛异常」 with the
    ``CodeLabels.require`` line named. The fourth case keeps exit 2 alive: a tree the report cannot
    read must never print a verdict.
    """
    repo_root = Path(__file__).resolve().parents[2]
    previous = Path.cwd()
    checks: List[str] = []
    skipped: List[str] = []
    failures: List[str] = []
    os.chdir(repo_root)
    try:
        try:
            classes, _stats = build_report()
        except ReportError as error:
            failures.append(f"真树上报告自己就跑不出结论：{error}")
            classes = {"1c": []}
        rows = classes["1c"]
        gap_row = next((item for item in rows if item["code"].startswith("CapabilityGapCodes.")), None)
        refusal_row = next((item for item in rows if item["code"].startswith("Refusals.")), None)

        with tempfile.TemporaryDirectory() as raw:
            root = Path(raw)

            if gap_row is None:
                skipped.append("缺口码只缺文案: 当前没有未登记的缺口码（标签补齐了？），这条判据没东西可验")
            else:
                gap_name = gap_row["code"].split(".", 1)[1]
                text_tree = _temp_tree(
                    root,
                    "gap-as-text",
                    "package dev.unimute.host;\n\n"
                    "import dev.unimute.failure.CapabilityGapCodes;\n\n"
                    "final class Emitter {\n"
                    "    String text() {\n"
                    f'        return "放弃：" + CapabilityGapCodes.Code.{gap_name}.code();\n'
                    "    }\n"
                    "}\n",
                )
                found, error = _report_in(text_tree)
                if error is not None:
                    failures.append(f"缺口码只缺文案: 临时树本该能被读，却报 {error}")
                elif _risk_of(found, gap_row["code"]) != "text":
                    failures.append(f"{gap_row['code']}: 只拼文字却被判成会抛")
                else:
                    checks.append(f"缺口码只拼文字 → 只缺文案（{gap_row['code']}）")

                record_tree = _temp_tree(
                    root,
                    "gap-in-refusal",
                    "package dev.unimute.host;\n\n"
                    "import dev.unimute.failure.CapabilityGapCodes;\n"
                    "import dev.unimute.failure.FailureClassifier;\n"
                    "import dev.unimute.failure.Refusals;\n\n"
                    "final class Emitter {\n"
                    "    Object refusal() {\n"
                    "        return Refusals.refuse(new FailureClassifier.Draft(\n"
                    f'                CapabilityGapCodes.Code.{gap_name}.code(), "subject", "CLS-006", "detail"));\n'
                    "    }\n"
                    "}\n",
                )
                found, error = _report_in(record_tree)
                if error is None:
                    failures.append(f"{gap_row['code']}: 缺口码进了拒绝记录，报告却照常出了结论")
                elif "缺口码落在拒绝记录构造点内" not in error:
                    failures.append(f"{gap_row['code']}: 报错原因不对（{error}）")
                else:
                    checks.append("缺口码进拒绝记录 → 拒绝出结论并说明口径被打破")

            if refusal_row is None:
                skipped.append("拒绝码会抛异常: 当前没有未登记的拒绝码，这条判据没东西可验")
            else:
                refusal_name = refusal_row["code"].split(".", 1)[1]
                throw_tree = _temp_tree(
                    root,
                    "refusal-in-record",
                    "package dev.unimute.host;\n\n"
                    "import dev.unimute.failure.FailureClassifier;\n"
                    "import dev.unimute.failure.Refusals;\n\n"
                    "final class Emitter {\n"
                    "    Object refusal() {\n"
                    "        return Refusals.refuse(new FailureClassifier.Draft(\n"
                    f'                Refusals.{refusal_name}, "subject", "CLS-006", "detail"));\n'
                    "    }\n"
                    "}\n",
                )
                found, error = _report_in(throw_tree)
                if error is not None:
                    failures.append(f"拒绝码会抛异常: 临时树本该能被读，却报 {error}")
                elif _risk_of(found, refusal_row["code"]) != "throw":
                    failures.append(f"{refusal_row['code']}: 由拒绝记录承载却没判成会抛")
                else:
                    sites = next(
                        item["throwsAt"] for item in found["1c"] if item["code"] == refusal_row["code"]
                    )
                    if not any("RefusalLine.java:70" in site for site in sites):
                        failures.append(f"{refusal_row['code']}: 抛点没指到 CodeLabels.require 那一行（{sites}）")
                    else:
                        checks.append(f"拒绝码经记录承载 → 会抛异常并给出抛点（{refusal_row['code']}）")

            blind_tree = _temp_tree(root, "no-test-tree", None, with_tests=False)
            _found, error = _report_in(blind_tree)
            if error is None or "missing" not in error:
                failures.append("缺 src/test 的树: 报告没有拒绝，『读不到表』与『没有不一致』又混成一个结果")
            else:
                checks.append("缺 src/test 的树 → 报告拒绝出结论（exit 2 那条路）")
    finally:
        os.chdir(previous)

    for line in checks:
        print(f"SELF TEST OK   {line}")
    for line in skipped:
        print(f"SELF TEST SKIP {line}")
    for line in failures:
        print(f"SELF TEST FAIL {line}")
    print(
        f"SELF TEST {len(checks) + len(failures)} cases: {len(checks)} passed, "
        f"{len(failures)} failed, {len(skipped)} skipped"
        + (f" — skipped reasons: {'; '.join(skipped)}" if skipped else " — skipped 0, nothing to declare")
    )
    return 0 if not failures else 1


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="码的 owner 一致性报告（只报不拦）")
    parser.add_argument("--json", action="store_true", help="machine-readable output")
    parser.add_argument(
        "--self-test",
        dest="self_test",
        action="store_true",
        help="prove the 会抛异常 criterion on synthetic trees (exit 1 when a case disagrees)",
    )
    parser.add_argument(
        "--class",
        dest="classes",
        action="append",
        choices=[name for name, _title, _rows in CLASSES],
        help="only this class of row (repeatable)",
    )
    args = parser.parse_args(argv)

    if args.self_test:
        return self_test()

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
                    "willThrow": {
                        "throw": [item["code"] for item in classes["1c"] if item["risk"] == "throw"],
                        "textOnly": [item["code"] for item in classes["1c"] if item["risk"] == "text"],
                        "consumers": stats["consumers"],
                    },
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
    print(render_wiring_note(stats["consumers"]))
    print("")
    for line in render_throw_section(classes["1c"], stats["consumers"]):
        print(line)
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
