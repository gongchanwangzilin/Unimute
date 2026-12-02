#!/usr/bin/env python3
"""金标判据的自测：证明「变化会响、新件会响」。

为什么需要这一档：`--check` 在干净数据上永远是绿的，而「永远绿」与「判据从来没生效」在日志里长得一样。
所以每次 matrix 都在 CI 上把两条负向路径真的跑一遍——**篡改一个字段，它必须红；塞一件金标里没有的制品，
它必须红**。三条正反用例（改字段 / 新件 / 原样）都在 CI 上留下原样输出，而不是只在某人的本机验过一次。

用法（matrix 作业在两次 --check 之后调用）：

    golden-selftest.py --detect-dir build --conflict-dir build \\
        --detect-golden tools/version-table/detect-golden.json \\
        --conflict-golden tools/version-table/conflict-golden.json

它只读写 `build/golden-selftest/` 下的临时件，不碰仓内金标。
"""

from __future__ import annotations

import json
import shutil
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent


def run(script: str, golden: Path, flag: str, directory: Path) -> tuple[int, str]:
    completed = subprocess.run(
        [sys.executable, str(HERE / script), "--check", "--golden", str(golden), flag, str(directory)],
        capture_output=True, text=True, check=False)
    return completed.returncode, completed.stdout + completed.stderr


def tamper_detect(source: Path, target: Path) -> str:
    payload = json.loads(source.read_text(encoding="utf-8"))
    artifacts = payload["artifacts"]
    label = sorted(artifacts)[0]
    original = artifacts[label]["namespace"]
    artifacts[label]["namespace"] = "unknown" if original != "unknown" else "mojmap"
    target.write_text(json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    return label


def tamper_conflict(source: Path, target: Path) -> str:
    payload = json.loads(source.read_text(encoding="utf-8"))
    artifacts = payload["artifacts"]
    label = sorted(artifacts)[0]
    original = artifacts[label]["kind"]
    artifacts[label]["kind"] = "NONE" if original != "NONE" else "SYMBOL_SPAN"
    target.write_text(json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    return label


def copy_with_newcomer(source: Path, target: Path, pattern: str) -> str:
    target.mkdir(parents=True, exist_ok=True)
    files = sorted(source.glob(pattern))
    for path in files:
        shutil.copy(path, target / path.name)
    first = files[0]
    newcomer = target / (first.name[:first.name.index("-") + 1] + "golden-selftest-newcomer.txt")
    shutil.copy(first, newcomer)
    return newcomer.name


def main(argv: list[str]) -> int:
    options: dict[str, str] = {}
    for index, argument in enumerate(argv):
        if argument.startswith("--") and index + 1 < len(argv):
            options[argument[2:]] = argv[index + 1]
    needed = ("detect-dir", "conflict-dir", "detect-golden", "conflict-golden")
    absent = [name for name in needed if name not in options]
    if absent:
        print("golden-selftest: 缺少参数 " + ", ".join("--" + name for name in absent), file=sys.stderr)
        return 2

    work = Path(options["detect-dir"]) / "golden-selftest"
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    checks: list[tuple[str, bool]] = []

    detect_drift = work / "detect-drift.json"
    label = tamper_detect(Path(options["detect-golden"]), detect_drift)
    code, output = run("detect-golden.py", detect_drift, "--detect-dir", Path(options["detect-dir"]))
    checks.append(("detect field-drift", code == 1 and "detect-regressed" in output))
    print("golden-selftest detect field-drift artifact=" + label + " exit=" + str(code)
          + " saw-regressed=" + str("detect-regressed" in output))

    detect_new = work / "detect-newcomer"
    newcomer = copy_with_newcomer(Path(options["detect-dir"]), detect_new, "detect-*.txt")
    code, output = run("detect-golden.py", Path(options["detect-golden"]), "--detect-dir", detect_new)
    checks.append(("detect newcomer", code == 1 and "golden-missing" in output))
    print("golden-selftest detect newcomer file=" + newcomer + " exit=" + str(code)
          + " saw-missing=" + str("golden-missing" in output))

    conflict_drift = work / "conflict-drift.json"
    label = tamper_conflict(Path(options["conflict-golden"]), conflict_drift)
    code, output = run("conflict-golden.py", conflict_drift, "--conflict-dir", Path(options["conflict-dir"]))
    checks.append(("conflict field-drift", code == 1 and "conflict-regressed" in output))
    print("golden-selftest conflict field-drift artifact=" + label + " exit=" + str(code)
          + " saw-regressed=" + str("conflict-regressed" in output))

    conflict_new = work / "conflict-newcomer"
    newcomer = copy_with_newcomer(Path(options["conflict-dir"]), conflict_new, "conflict-*.txt")
    code, output = run("conflict-golden.py", Path(options["conflict-golden"]), "--conflict-dir", conflict_new)
    checks.append(("conflict newcomer", code == 1 and "golden-missing" in output))
    print("golden-selftest conflict newcomer file=" + newcomer + " exit=" + str(code)
          + " saw-missing=" + str("golden-missing" in output))

    failed = [name for name, ok in checks if not ok]
    print("golden-selftest total=" + str(len(checks)) + " passed=" + str(len(checks) - len(failed))
          + " failed=" + str(failed))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
