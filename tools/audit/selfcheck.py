#!/usr/bin/env python3
"""反证脚本：在临时目录造已知答案的样本，两个方向都验。

正方向：造出已知的「隐藏错误」，扫描器必须命中，且命中行必须与声明行一致。
反方向：造出「写法怪异但正确」的代码，扫描器必须不报。

样本用 `// EXPECT:` 标注期望（`category/severity` 或 `none`），断言按文件+行精确比对，
所以「指错位置」也会让脚本失败。临时目录每次新建，跑完删掉，不往仓库里落任何东西。

用法：python tools/audit/selfcheck.py
退出码：0 全部通过；1 有断言失败。
"""

from __future__ import annotations

import os
import shutil
import sys
import tempfile

sys.dont_write_bytecode = True  # 不在仓库里留 __pycache__
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import hidden_audit as ha  # noqa: E402

FIXTURES = {
    # ---- 正方向：五个已知隐藏错误（形态 1 的四类，各一条） ----
    "src/main/java/fx/Positives.java": '''package fx;

/** 反证样本：这里每一条都是已知的「承载了但没人消费」。 */
public final class Positives {

    public final String carrier;

    /** 只被赋值、从不被读取的字段。 */
    public String neverRead; // EXPECT: write-only-field/HIGH

    public Positives(String carrier) {
        this.carrier = carrier;
        this.neverRead = carrier;
    }

    /** 旗舰形态：判断写好了，没有任何调用方按它拒绝。 */
    public boolean hasUnrecognized() { // EXPECT: unconsumed/HIGH
        return false;
    }

    /** 普通公开方法，全仓 0 引用。 */
    public String describeCarrier() { // EXPECT: unconsumed/MED
        return carrier;
    }

    /** 只有 src/test 调用的产品方法。 */
    public static String onlyTestsCallThis() { // EXPECT: test-only/HIGH
        return "x";
    }
}
''',
    "src/main/java/fx/Code.java": '''package fx;

/** 枚举常量里有一个从来没人用。 */
enum Code {
    USED,
    NEVER_USED // EXPECT: unconsumed/HIGH
}
''',
    "src/main/java/fx/Shape.java": '''package fx;

public interface Shape {
    int value();

    int doubled();
}
''',
    # ---- 反方向：写法怪异但正确，一条都不许报 ----
    "src/main/java/fx/Negatives.java": '''package fx;

/** 反证样本：这些形态看起来像未消费，其实都被消费了。 */
public final class Negatives implements Shape {

    /** 本文件里以裸名使用（不是外部引用），不许报 unconsumed。 */
    public static final int EXIT_CHILD_FAILED = 3; // EXPECT: internal-only/MED

    @Override
    public int value() { // EXPECT: none
        return 1;
    }

    /** 没有 @Override，但由接口派发调用（Caller 里 shape.doubled()）。 */
    public int doubled() { // EXPECT: none
        return value() * 2;
    }

    /** 只通过方法引用被消费。 */
    public void run() { // EXPECT: none
    }

    private int exitCode() {
        return EXIT_CHILD_FAILED;
    }
}
''',
    "src/main/java/fx/Caller.java": '''package fx;

public final class Caller {

    public int use(Shape shape) {
        Runnable job = new Negatives()::run;
        job.run();
        return shape.doubled() + shape.value() + new Observable().size;
    }
}
''',
    "src/main/java/fx/Unused.java": '''package fx;

/** 真的引用了 Code.USED，所以 USED 不该被报（对照项：有消费者就不许命中）。 */
public final class Unused {

    public Code defaultCode() {
        return Code.USED;
    }
}
''',
    "src/main/java/fx/Observable.java": '''package fx;

/** 公开字段在别的文件里以 `obj.size` 被读取，所以不许报未消费。 */
public final class Observable {

    public int size = 0; // EXPECT: none
}
''',
    "src/test/java/fx/PositiveTest.java": '''package fx;

public final class PositiveTest {

    public String call() {
        return Positives.onlyTestsCallThis();
    }
}
''',
}


def write_fixtures(root: str) -> None:
    for rel, body in FIXTURES.items():
        path = os.path.join(root, rel.replace("/", os.sep))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(body)


def scan(root: str):
    units, skipped_files = ha.collect_units(root)
    indexes = {u.rel: ha.classify_refs(u) for u in units}
    findings, skipped, _detail = ha.shape1(units, indexes)
    return units, findings, skipped, skipped_files


def collect_expectations(units):
    expects = []
    for u in units:
        for no, raw in enumerate(u.lines, start=1):
            idx = raw.find("// EXPECT:")
            if idx < 0:
                continue
            want = raw[idx + len("// EXPECT:"):].strip()
            expects.append((u.rel, no, want))
    return expects


def main() -> int:
    root = tempfile.mkdtemp(prefix="hidden-audit-selfcheck-")
    try:
        write_fixtures(root)
        units, findings, _skipped, skipped_files = scan(root)
        if skipped_files:
            print(f"FAIL: 反证样本有文件没能解析: {skipped_files}")
            return 1

        by_loc = {}
        for f in findings:
            by_loc.setdefault((f.file, f.line), []).append(f)

        rows, failures = [], 0
        for rel, line, want in collect_expectations(units):
            hits = by_loc.get((rel, line), [])
            src = next(u for u in units if u.rel == rel).lines[line - 1].strip()
            if want == "none":
                ok = not hits
                got = "无命中" if ok else ", ".join(f"{h.category}/{h.severity}" for h in hits)
            else:
                cat, sev = want.split("/")
                hit = next((h for h in hits if h.category == cat and h.severity == sev), None)
                ok = hit is not None
                got = (f"{hit.category}/{hit.severity}" if hit
                       else (", ".join(f"{h.category}/{h.severity}" for h in hits) or "无命中"))
            failures += 0 if ok else 1
            rows.append((("PASS" if ok else "FAIL"), f"{rel}:{line}", want, got, src[:56]))

        width = max(len(r[1]) for r in rows)
        print(f"反证样本：{sum(1 for r in FIXTURES if r.startswith('src/main'))} 个 main 文件、"
              f"{sum(1 for r in FIXTURES if r.startswith('src/test'))} 个 test 文件")
        print(f"扫描器共报 {len(findings)} 条；断言 {len(rows)} 条\n")
        for status, loc, want, got, src in rows:
            print(f"  [{status}] {loc:<{width}}  期望 {want:<24} 实得 {got:<24} | {src}")
        print()
        if failures:
            print(f"FAIL: {failures} 条断言不成立")
            return 1
        print(f"PASS: {len(rows)} 条断言全部成立（{len(findings)} 条命中，"
              f"其中正方向必须命中、反方向必须不报）")
        return 0
    finally:
        shutil.rmtree(root, ignore_errors=True)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())
