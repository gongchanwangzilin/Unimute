#!/usr/bin/env python3
"""把一批 ``xver`` 输出分成三种答案，并给出每种答案的条数与第一条凭据。

三种答案按**证据强度**排序，顺序不能调换：

1. ``MISSING_SYMBOLS``（它碰的东西在目标版本里不存在）—— 只要有一条否定证据就归这里。否定证据是在
   ``view=COMPLETE`` 的那一档引用上得出的，所以它比「未证」强：我们确实查过，确实没有。
2. ``CANNOT_TELL``（我们的视野不全，说不清）—— 没有任何否定证据，但至少一条判定落在未证那一档。
   **未证不是通过**：把它记成 ``SYMBOLS_EXIST`` 就是假绿，正是这张表要避免的那种行。
3. ``SYMBOLS_EXIST``（它只碰了存在的东西）—— 只有当三条判定都是肯定结论、且每条 ``view=COMPLETE``
   时才成立。代码里还有第二道闸（``XVersionReport`` 构造时抛），这里是第一道。

用法：``group-matrix.py <label>:<artifactVersion>:<loader>:<target>:<xver 输出文件> ...``
"""

from __future__ import annotations

import re
import sys

NEGATIVE = {"XV_CALLS_ABSENT_SYMBOL", "XV_TOUCHES_ABSENT_TARGET"}

# 否定证据分两级，因为它们的**强度不同**：
#
# * **类级**（`XV_CALL_CLASS_ABSENT` / `XV_TARGET_CLASS_ABSENT`）：类名在覆盖范围内是完整的，所以
#   「这个类在目标版本里没有」是可以写进结论的否定；
# * **成员级**（`XV_CALL_MEMBER_ABSENT` / `XV_TARGET_MEMBER_ABSENT`）：我们的表只画**原版符号面**。
#   加载器补丁在运行期往原版类里加的成员（Fabric API 的 `BlockEntity#getRenderData`、Forge 的
#   `ItemBlockRenderTypes#setRenderLayer`、NeoForge 的 `GlStateManager.BLEND`）在这张表里一律查不到，
#   而制品是按那个补丁后的运行期编译的。所以成员级查不到**不能**直接记成「模组碰了不存在的东西」——
#   它是一条边界（缺席有主），不是一个缺陷指控。
CLASS_ABSENT = {"XV_CALL_CLASS_ABSENT", "XV_TARGET_CLASS_ABSENT"}
MEMBER_ABSENT = {"XV_CALL_MEMBER_ABSENT", "XV_TARGET_MEMBER_ABSENT"}
UNPROVEN = {
    "XV_UNPROVEN",
    "XV_CALLS_NO_ABSENT_UNPROVEN",
    "XV_NO_MODIFICATION_UNPROVEN",
    "XV_TARGETS_NO_ABSENT_UNPROVEN",
}
AFFIRMATIVE = {"XV_CALLS_EXISTING_ONLY", "XV_NO_HOST_MODIFICATION", "XV_NO_ABSENT_TARGET"}

JUDGEMENT = re.compile(
    r"^xver-judgement id=(?P<id>\S+) verdict=(?P<verdict>\S+) .*?view=(?P<view>COMPLETE|INCOMPLETE)"
    r".*?findings=(?P<findings>\d+)")
FINDING = re.compile(r"^xver-finding judgement=(?P<id>\S+) code=(?P<code>\S+) symbol=(?P<symbol>\S+)"
                     r"(?: where=(?P<where>\S+))?")
REASON = re.compile(r"reasons=(?P<reasons>.+)$")
ABORT = re.compile(r"^xver-abort (?P<code>\S+) .*?detail=(?P<detail>.+)$")


def parse(path: str) -> dict:
    judgements: dict[str, dict] = {}
    first_finding: dict[str, str] = {}
    codes: dict[str, set[str]] = {}
    first_where: dict[str, str] = {}
    first_reason: dict[str, str] = {}
    abort: str | None = None
    with open(path, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            match = JUDGEMENT.match(line)
            if match:
                reasons = REASON.search(line)
                judgements[match.group("id")] = {
                    "verdict": match.group("verdict"),
                    "view": match.group("view"),
                    "findings": int(match.group("findings")),
                    "reason": (reasons.group("reasons").split(" skipped=")[0][:160] if reasons else ""),
                }
                continue
            aborted = ABORT.match(line.strip())
            if aborted and abort is None:
                abort = "abort=" + aborted.group("code") + " " + aborted.group("detail")[:140]
            finding = FINDING.match(line)
            if finding:
                code = finding.group("code")
                codes.setdefault(finding.group("id"), set()).add(code)
                if finding.group("id") not in first_finding:
                    first_finding[finding.group("id")] = code + " " + finding.group("symbol")
                    if finding.group("where"):
                        first_where[finding.group("id")] = finding.group("where")
    return {"judgements": judgements, "first_finding": first_finding,
            "codes": codes, "first_where": first_where, "abort": abort}


def classify(parsed: dict) -> tuple[str, str]:
    """返回 (答案, 驱动这条答案的那一行凭据)。"""
    judgements = parsed["judgements"]
    if not judgements:
        if parsed.get("abort"):
            return "CANNOT_TELL", parsed["abort"]
        return "CANNOT_TELL", "没有判决行：这次没跑起来，不是「都通过」"
    for judgement_id in ("CALLS", "MODIFIES", "TARGETS"):
        entry = judgements.get(judgement_id)
        if entry and entry["verdict"] in NEGATIVE:
            if parsed["codes"].get(judgement_id, set()) & CLASS_ABSENT:
                evidence = parsed["first_finding"].get(judgement_id, judgement_id + " 有类级否定证据")
                return "MISSING_SYMBOLS", judgement_id + " " + entry["verdict"] + " " + evidence
            if not parsed["codes"].get(judgement_id, set()) & MEMBER_ABSENT:
                evidence = parsed["first_finding"].get(judgement_id, judgement_id + " 有否定证据")
                return "MISSING_SYMBOLS", judgement_id + " " + entry["verdict"] + " " + evidence
    for judgement_id in ("CALLS", "MODIFIES", "TARGETS"):
        entry = judgements.get(judgement_id)
        if entry and (parsed["codes"].get(judgement_id, set()) & MEMBER_ABSENT):
            evidence = parsed["first_finding"].get(judgement_id, judgement_id + " 有成员级否定证据")
            where = parsed["first_where"].get(judgement_id, "?")
            return ("CANNOT_TELL",
                    "成员级查不到，而表只画原版符号面（加载器补丁加的成员在这里同样查不到）："
                    + evidence + " 调用方=" + where)
    for judgement_id in ("CALLS", "MODIFIES", "TARGETS"):
        entry = judgements.get(judgement_id)
        if entry and entry["verdict"] in UNPROVEN:
            return "CANNOT_TELL", judgement_id + " " + entry["verdict"] + " 未核的部分：" + entry["reason"]
    incomplete = [key for key, value in judgements.items() if value["view"] != "COMPLETE"]
    if incomplete:
        return "CANNOT_TELL", "view 不完整但没有未证码：" + ",".join(incomplete)
    unclassified = [key for key, value in judgements.items() if value["verdict"] not in AFFIRMATIVE]
    if unclassified:
        return "CANNOT_TELL", "有判定既不是肯定也不是未证：" + ",".join(unclassified)
    return "SYMBOLS_EXIST", "三条判定都是肯定结论且 view=COMPLETE"


def main(argv: list[str]) -> int:
    if not argv:
        print("用法: group-matrix.py <label>:<artifactVersion>:<loader>:<target>:<output> ...", file=sys.stderr)
        return 2
    rows = []
    for spec in argv:
        parts = spec.split(":", 4)
        if len(parts) != 5:
            print("group-matrix: 参数不是 label:version:loader:target:output —— " + spec, file=sys.stderr)
            return 2
        label, artifact_version, loader, target, path = parts
        parsed = parse(path)
        answer, evidence = classify(parsed)
        verdicts = ",".join(
            judgement + "=" + parsed["judgements"].get(judgement, {}).get("verdict", "MISSING")
            for judgement in ("CALLS", "MODIFIES", "TARGETS"))
        rows.append({
            "label": label,
            "artifactVersion": artifact_version,
            "loader": loader,
            "target": target,
            "answer": answer,
            "verdicts": verdicts,
            "evidence": evidence,
        })

    for row in sorted(rows, key=lambda item: (item["answer"], item["label"], item["target"])):
        print("matrix-row label=" + row["label"] + " artifact=" + row["artifactVersion"]
              + " loader=" + row["loader"] + " target=" + row["target"] + " answer=" + row["answer"]
              + " verdicts=[" + row["verdicts"] + "] evidence=" + row["evidence"])

    print("")
    for answer in ("SYMBOLS_EXIST", "MISSING_SYMBOLS", "CANNOT_TELL"):
        group = [row for row in rows if row["answer"] == answer]
        labels = ",".join(row["label"] + "@" + row["target"] for row in group)
        print("matrix-group answer=" + answer + " count=" + str(len(group)) + " rows=" + (labels if labels else "-"))
        if group:
            first = sorted(group, key=lambda item: (item["label"], item["target"]))[0]
            print("matrix-first answer=" + answer + " row=" + first["label"] + "@" + first["target"]
                  + " line=" + first["evidence"])

    print("")
    print("matrix-total rows=" + str(len(rows))
          + " symbols_exist=" + str(sum(1 for row in rows if row["answer"] == "SYMBOLS_EXIST"))
          + " missing_symbols=" + str(sum(1 for row in rows if row["answer"] == "MISSING_SYMBOLS"))
          + " cannot_tell=" + str(sum(1 for row in rows if row["answer"] == "CANNOT_TELL")))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
