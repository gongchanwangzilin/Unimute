#!/usr/bin/env python
"""定位比对的空白自证：同一输入，唯一变量是「比对前是否压空白」。

背景：`hidden_audit.py` 的 `verify_locations` 会把「命中行不含成员名也不含证据」判成
**扫描器自身缺陷**（退出码 4，于是整份报告按工具自己的契约不可采信）。实测 `HE2-0347`
就是被这件事挡住的：源码那行原文 `return  false;`（两个空格），证据是 `return false;`。

这个脚本用那一处造一个最小输入（一条 Unit + 一条 Finding，取自 `IForgeBlock#isFertile` 的形态），
分别按**修前**（直接子串比对）与**修后**（`_squeeze_ws` 压空白再比）跑一遍：

    修前：命中判据为 False → verify_locations 报 1 条 FAIL
    修后：命中判据为 True  → verify_locations 报 0 条

两行都在 stdout；退出码 0 表示「自证成立」（修前必红、修后必绿），1 表示自证不成立
（说明这次改动没起作用，或把别的形态一起放宽了）。

    python tools/audit/locate_whitespace_selfproof.py
"""
from __future__ import annotations

import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import hidden_audit as audit  # noqa: E402  (需要先把它所在目录放进 sys.path)


def main() -> int:
    # 最小输入：一行源码 + 一条命中。内容取自真实形态（HE2-0347 / IForgeBlock#isFertile），
    # 但只保留判据需要的那几个字段，避免把整个仓库拖进来。
    rel = "src/main/java/net/minecraftforge/common/extensions/IForgeBlock.java"
    source_line = "        return  false;"
    unit = audit.Unit(
        path="/dev/null",
        rel=rel,
        package="net.minecraftforge.common.extensions",
        is_test=False,
        src=source_line,
        lines=[source_line],
        toks=[],
        comments=[],
        types=[],
        members=[],
    )
    finding = audit.Finding(
        hid="HE2-0347",
        shape=2,
        category="stub-return",
        severity="HIGH",
        confidence="HIGH",
        file=rel,
        line=1,
        member="IForgeBlock#isFertile",
        evidence="return false;",
        kind="stub",
        snippet=[source_line],
    )

    evidence = finding.evidence.replace("…", "").strip()
    before_hit = evidence[:25] in unit.lines[0].strip()
    after_hit = audit._squeeze_ws(evidence)[:25] in audit._squeeze_ws(unit.lines[0])

    before_bad = [] if before_hit else ["（按修前判据：这一行不含证据，报 FAIL）"]
    after_bad = audit.verify_locations([unit], [finding])

    print(f"source        = {source_line!r}")
    print(f"evidence      = {evidence!r}")
    print(f"before (raw substring)      hit={before_hit}  failures={len(before_bad)}")
    print(f"after  (whitespace-squeezed) hit={after_hit}  failures={len(after_bad)}")

    ok = (not before_hit) and after_hit and not after_bad
    print("SELFPROOF: " + ("OK (before=red, after=green, only variable is whitespace normalization)"
                          if ok else "FAILED"))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
