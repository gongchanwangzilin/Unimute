#!/usr/bin/env python3
"""检测档的金标：把「制品自己说了什么」钉成仓内文件，逐字段比对。

为什么需要它：`detect-cross-check` 比的是「检测结论 vs 语料表里手填的两列」，而手填列是我们过去某次
人眼判断——**两边一起错就不会响**。金标是另一条独立的参照：它记的是「上一次我们核过的检测结论长什么样」，
任何字段漂移都会打一行 `detect-regressed`。

两条纪律（缺一条金标就会退化成自动写回）：

1. **`--update` 只在人工触发时跑**，CI 只跑 `--check`。测试/流水线不许自己把金标改掉——
   自己改自己的期望值，等于没有期望值。
2. 金标里存**当时的判断依据**：描述符名、`declared … → 区间` 那几行、加载器约束原文、四格计数。
   将来有人问「为什么这件判成 srg」，答案在文件里，不用翻日志。

用法：

    detect-golden.py --check  --golden <金标.json> --detect-dir build
    detect-golden.py --update --golden <金标.json> --detect-dir build

`--detect-dir` 里放的是 `detect-<label>.txt`（`xver --detect` 的原始输出，含 `detect-evidence` 与
`detect-summary` 两类行）。金标缺哪件就报 `golden-missing artifact=…`，**不许静默通过**。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

FORMAT_VERSION = 1

FIELDS = ("descriptors", "range", "namespace", "candidates", "verdicts", "signals", "loaderConstraints",
          "evidence")


def parse_detect(path: Path) -> dict[str, object]:
    evidence: list[str] = []
    summary = ""
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if line.startswith("detect-evidence "):
            evidence.append(line[len("detect-evidence "):])
        elif line.startswith("detect-summary "):
            summary = line[len("detect-summary "):]

    record: dict[str, object] = {
        "descriptors": [],
        "range": None,
        "namespace": "unknown",
        "candidates": [],
        "verdicts": {},
        "signals": {},
        "loaderConstraints": [],
        "evidence": evidence,
    }
    declared: list[str] = []
    for line in evidence:
        if line.startswith("descriptor=") and " bytes=" in line:
            record["descriptors"].append(line[len("descriptor="):].split(" bytes=")[0])
        elif line.startswith("declared ") and " → " in line:
            declared.append(line)
        elif line.startswith("loader-constraint "):
            record["loaderConstraints"].append(line.split(" unmapped=")[0])
        elif line.startswith("namespace-signals "):
            for token in line.split(" ")[1:]:
                if "=" in token:
                    key, value = token.split("=", 1)
                    record["signals"][key] = int(value) if value.lstrip("-").isdigit() else value
        elif line.startswith("range-check "):
            match = re.match(r"range-check version=(\S+) range=(\S*) verdict=(\S+)", line)
            if match:
                record["verdicts"][match.group(1)] = match.group(3)

    # 结论行与证据行必须说同一件事：两处不一致就是两套真值，宁可当场停下。
    #
    # 分工要写清：命名空间是**推断**（结论行是唯一来源），证据行只提供它依据的四格计数；
    # 描述符与候选两边都能算出来，必须一致。
    if summary:
        got = parse_summary(summary)
        record["namespace"] = got.get("namespace", "unknown")
        record["candidates"] = got.get("candidates", [])
        if not any(line.startswith("namespace-signals ") for line in evidence):
            raise SystemExit("detect-golden: 结论行给了 namespace=" + str(record["namespace"])
                             + "，但证据里没有 namespace-signals 那一行")
        for key in ("descriptors", "candidates"):
            if key in got and got[key] != record[key]:
                raise SystemExit("detect-golden: 结论行与证据行不一致 field=" + key
                                 + " summary=" + str(got[key]) + " evidence=" + str(record[key]))
    if declared:
        record["range"] = declared[0].split(" → ", 1)[1]
    record["descriptors"] = sorted(set(record["descriptors"]))
    record["evidence"] = [line for line in evidence if not line.startswith("range-check ")]
    return record


def parse_summary(summary: str) -> dict[str, object]:
    out: dict[str, object] = {}
    match = re.search(r"descriptors=(\[[^\]]*\])", summary)
    if match:
        out["descriptors"] = sorted(re.findall(r"[^\[\],\s]+", match.group(1)))
    match = re.search(r" namespace=([A-Za-z_]+) candidates=", summary)
    if match:
        out["namespace"] = match.group(1)
    match = re.search(r"candidates=(\[[^\]]*\])", summary)
    if match:
        out["candidates"] = re.findall(r"[^\[\],\s]+", match.group(1))
    match = re.search(r"range=(\S+)", summary)
    if match:
        out["range"] = None if match.group(1) == "(未声明)" else match.group(1)
    return out


def load_inputs(detect_dir: Path) -> dict[str, dict[str, object]]:
    inputs: dict[str, dict[str, object]] = {}
    for path in sorted(detect_dir.glob("detect-*.txt")):
        label = path.name[len("detect-"):-len(".txt")]
        inputs[label] = parse_detect(path)
    return inputs


def main(argv: list[str]) -> int:
    golden_path = detect_dir = None
    mode = None
    for index, argument in enumerate(argv):
        if argument == "--check":
            mode = "check"
        elif argument == "--update":
            mode = "update"
        elif argument == "--golden" and index + 1 < len(argv):
            golden_path = Path(argv[index + 1])
        elif argument == "--detect-dir" and index + 1 < len(argv):
            detect_dir = Path(argv[index + 1])
    if mode is None or golden_path is None or detect_dir is None:
        print("用法: detect-golden.py --check|--update --golden <金标.json> --detect-dir <含 detect-*.txt 的目录>",
              file=sys.stderr)
        return 2

    current = load_inputs(detect_dir)
    if not current:
        print("detect-golden: " + str(detect_dir) + " 里没有 detect-*.txt —— 金标没有任何可比对的输入", file=sys.stderr)
        return 2

    if mode == "update":
        payload = {
            "formatVersion": FORMAT_VERSION,
            "note": "检测档金标：由 xver --detect 的真实输出生成，--update 只在人工触发时跑。"
                    "evidence 一栏是当时的判断依据原文。",
            "artifacts": current,
        }
        golden_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
                               encoding="utf-8")
        print("golden-updated artifacts=" + str(len(current)) + " path=" + str(golden_path))
        return 0

    if not golden_path.exists():
        print("detect-golden: 金标不存在 " + str(golden_path) + " —— 先跑一次 --update 并提交它", file=sys.stderr)
        return 2
    stored = json.loads(golden_path.read_text(encoding="utf-8")).get("artifacts", {})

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
                print("detect-regressed field=" + field + " artifact=" + label
                      + " was=" + compact(was.get(field)) + " now=" + compact(now.get(field)))
                changed += 1
        if changed == 0:
            print("detect-golden-ok artifact=" + label)
        regressions += changed
    extra = sorted(set(stored) - set(current))
    for label in extra:
        print("golden-unused artifact=" + label)
    print("detect-golden-total artifacts=" + str(len(current)) + " regressed_fields=" + str(regressions)
          + " missing_artifacts=" + str(missing))
    return 1 if regressions or missing else 0


def compact(value: object) -> str:
    text = json.dumps(value, ensure_ascii=False, sort_keys=True)
    return text if len(text) <= 200 else text[:197] + "..."


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
