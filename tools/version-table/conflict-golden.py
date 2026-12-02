#!/usr/bin/env python3
"""冲突档的金标：把「这件制品要的是不是一个不存在的版本」钉成仓内文件，逐字段比对。

与 `detect-golden.py` 同一个规矩（`--check` 在 CI 上跑、`--update` 只人工触发、字段变化打一行
`conflict-regressed` 并退出 1、金标里没有的制品打 `golden-missing` 也算红），两处刻意的差别：

1. **不把「0 冲突」写成恒真断言。** 今天八件全是 `NONE`，如果把「冲突数 = 0」当结论行钉住，
   它读起来像「冲突检测永远为 0」。所以钉的是**清单**：`satisfyingNone`（本次没有任何版本能满足的制品）
   现在是空数组；将来它非空，差异行会直接把那几件点名。
2. **逐件钉，不钉总数。** `kind` / `satisfying` / `declared` / 判过的类数 / 跨版本分裂的类数 /
   见证条数与见证原文，一件一行；总数那种口径一旦变化就分不清是哪件动了。

用法：

    conflict-golden.py --check  --golden <金标.json> --conflict-dir build
    conflict-golden.py --update --golden <金标.json> --conflict-dir build
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

FORMAT_VERSION = 1

FIELDS = ("kind", "namespace", "judgedVersions", "satisfying", "declared", "classesJudged", "classesUncovered",
          "spanningClasses", "witnesses", "witnessLines", "reason")


def parse_conflict(path: Path) -> dict[str, object]:
    record: dict[str, object] = {
        "kind": "UNKNOWN",
        "namespace": "unknown",
        "judgedVersions": [],
        "satisfying": [],
        "declared": [],
        "classesJudged": 0,
        "classesUncovered": 0,
        "spanningClasses": 0,
        "witnesses": 0,
        "witnessLines": [],
        "reason": "",
    }
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        while line.startswith("conflict-summary "):
            line = line[len("conflict-summary "):]
        if line.startswith("conflict-reason "):
            record["reason"] = line[len("conflict-reason "):]
        elif line.startswith("conflict-witness "):
            record["witnessLines"].append(line[len("conflict-witness "):])
        elif line.startswith("artifact="):
            record["namespace"] = value_of(line, "namespace") or "unknown"
            record["kind"] = value_of(line, "kind") or "UNKNOWN"
            record["judgedVersions"] = list_of(line, "versions")
            record["satisfying"] = list_of(line, "satisfying")
            record["declared"] = list_of(line, "declared")
            record["classesJudged"] = number_of(line, "classes-judged")
            record["classesUncovered"] = number_of(line, "classes-uncovered")
            record["spanningClasses"] = number_of(line, "spanning-classes")
            record["witnesses"] = number_of(line, "witnesses")
    if record["witnesses"] != len(record["witnessLines"]):
        raise SystemExit("conflict-golden: 汇总行说 witnesses=" + str(record["witnesses"])
                         + "，实际见证行 " + str(len(record["witnessLines"])) + " 条")
    return record


def value_of(line: str, key: str) -> str | None:
    match = re.search(r"(?:^|\s)" + re.escape(key) + r"=(\S+)", line)
    return match.group(1) if match else None


def list_of(line: str, key: str) -> list[str]:
    match = re.search(r"(?:^|\s)" + re.escape(key) + r"=\[([^\]]*)\]", line)
    return [] if not match else [item.strip() for item in match.group(1).split(",") if item.strip()]


def number_of(line: str, key: str) -> int:
    value = value_of(line, key)
    return int(value) if value and value.lstrip("-").isdigit() else 0


def load_inputs(directory: Path) -> dict[str, dict[str, object]]:
    inputs: dict[str, dict[str, object]] = {}
    for path in sorted(directory.glob("conflict-*.txt")):
        inputs[path.name[len("conflict-"):-len(".txt")]] = parse_conflict(path)
    return inputs


def satisfying_none(artifacts: dict[str, dict[str, object]]) -> list[str]:
    return sorted(label for label, record in artifacts.items() if not record["satisfying"])


def main(argv: list[str]) -> int:
    golden_path = directory = None
    mode = None
    for index, argument in enumerate(argv):
        if argument == "--check":
            mode = "check"
        elif argument == "--update":
            mode = "update"
        elif argument == "--golden" and index + 1 < len(argv):
            golden_path = Path(argv[index + 1])
        elif argument == "--conflict-dir" and index + 1 < len(argv):
            directory = Path(argv[index + 1])
    if mode is None or golden_path is None or directory is None:
        print("用法: conflict-golden.py --check|--update --golden <金标.json> --conflict-dir <含 conflict-*.txt 的目录>",
              file=sys.stderr)
        return 2

    current = load_inputs(directory)
    if not current:
        print("conflict-golden: " + str(directory) + " 里没有 conflict-*.txt —— 金标没有可比对的输入", file=sys.stderr)
        return 2

    if mode == "update":
        payload = {
            "formatVersion": FORMAT_VERSION,
            "note": "冲突档金标：由 xver --conflict 的真实输出生成，--update 只在人工触发时跑。"
                    "satisfyingNone 列的是「没有任何版本能满足」的制品，空数组表示本次没有这种制品。",
            "satisfyingNone": satisfying_none(current),
            "artifacts": current,
        }
        golden_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
                               encoding="utf-8")
        print("conflict-golden-updated artifacts=" + str(len(current))
              + " satisfying-none=" + str(len(payload["satisfyingNone"])) + " path=" + str(golden_path))
        return 0

    if not golden_path.exists():
        print("conflict-golden: 金标不存在 " + str(golden_path) + " —— 先跑一次 --update 并提交它", file=sys.stderr)
        return 2
    payload = json.loads(golden_path.read_text(encoding="utf-8"))
    stored = payload.get("artifacts", {})

    regressions = 0
    missing = 0
    for label in sorted(current):
        if label not in stored:
            print("golden-missing artifact=" + label)
            missing += 1
            continue
        was = stored[label]
        now = current[label]
        changed = 0
        for field in FIELDS:
            if was.get(field) != now.get(field):
                print("conflict-regressed field=" + field + " artifact=" + label
                      + " was=" + compact(was.get(field)) + " now=" + compact(now.get(field)))
                changed += 1
        if changed == 0:
            print("conflict-golden-ok artifact=" + label)
        regressions += changed
    stored_none = payload.get("satisfyingNone", [])
    now_none = satisfying_none(current)
    if stored_none != now_none:
        print("conflict-regressed field=satisfyingNone artifact=(all) was=" + compact(stored_none)
              + " now=" + compact(now_none))
        regressions += 1
    print("conflict-golden-summary artifacts=" + str(len(current)) + " satisfyingNone=" + str(now_none)
          + " regressed_fields=" + str(regressions) + " missing_artifacts=" + str(missing))
    return 1 if regressions or missing else 0


def compact(value: object) -> str:
    text = json.dumps(value, ensure_ascii=False, sort_keys=True)
    return text if len(text) <= 200 else text[:197] + "..."


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
