"""形态 6：拒绝路径实测 —— 把真实制品喂给产品入口，拿产出的码对照静态台账与码表。

静态审计只能证明「这个码有人会抛」，证不了「它会对着真实制品真的抛出来」。
本靶做的是对账，三栏并列：

  实测产出   → 真实 JVM 跑出来的码（来自 stdout 的 `refusal KIND/CODE clause=…` 行）
  码表登记   → 静态台账认得的声明（枚举 / `public static final String X = "X"`）
  静态判定   → 同一个码在台账里的 verdict（ok / unregistered / const-drift / declared-only …）

三条读数各有各的用处：
  实测有、码表没有        → 真实拒绝在用未登记的码（统计与文档都不会跟着它走）；
  实测有、静态说从不产出  → 静态判据错（假缺口），必须先修判据再报缺口；
  码表有、实测没有        → **不等于**死码：语料只有这么多。这一栏只作线索，不下结论。

用法：
  python tools/audit/runtime_codes.py --root <源码树> --classpath <cp> --host <客户端 jar> \
      --jars <目录> [--out <报告目录>]

约定（与仓库验收口径一致）：
  * 拒绝证据在 **stdout**：首行 `REFUSED`，随后逐条 `refusal KIND/CODE clause=… subject=… detail=…`；
  * stderr 只有崩溃诊断（`ERROR 加载器自身崩溃`）与用法错误；
  * 退出码 1 既可能是「带码拒绝」也可能是「JVM 起不来」（例如主类找不到），
    所以退出码单独看永远不够——必须同时看到 `REFUSED` 行，否则一律按「没跑起来」记录。
"""
import argparse
import collections
import json
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import hidden_audit as ha  # noqa: E402

REFUSAL_LINE = re.compile(r"^refusal (\w+)/(\w+) clause=(\S+) subject=(.*?) detail=(.*)$")
DEFAULT_JAVA = ("D:/Minecraft/meta/java_versions/"
                "mojang-java-runtime-epsilon-windows-x64-b374544c680d/bin/java.exe")


def run_one(java, classpath, root, host, jar, timeout):
    """跑一件制品，返回退出码、判决行、拒绝码与 stderr 形态。"""
    proc = subprocess.run(
        [java, "-Xmx3g", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
         "-Dstderr.encoding=UTF-8", f"-Dunimute.repoRoot={root}",
         "-cp", classpath, "dev.unimute.host.LoaderMain", host, jar],
        capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)
    codes, kinds, clauses = [], [], set()
    details = {}
    for line in proc.stdout.splitlines():
        hit = REFUSAL_LINE.match(line.strip())
        if hit:
            kinds.append(hit.group(1))
            codes.append(hit.group(2))
            clauses.add(hit.group(3))
            # 每个码留一条原始 detail：判「我们自己判死的」要证据，不要印象
            details.setdefault(hit.group(2), {
                "kind": hit.group(1), "subject": hit.group(4), "detail": hit.group(5)[:400]})
    lines = proc.stdout.splitlines()
    return {
        "jar": os.path.basename(jar),
        "exit": proc.returncode,
        # 「跑起来了」的唯一硬证据：产品自己的判决行。没有它，退出码 1 说明不了任何事。
        "verdict": (lines[0].strip() if lines else ""),
        "codes": sorted(set(codes)),
        "refusals": len(codes),
        "kinds": sorted(set(kinds)),
        "clauses": sorted(clauses),
        "details": details,
        "stderr_head": proc.stderr.strip().splitlines()[:2],
        "exception_in_stream": "Exception in thread" in proc.stdout or "Exception in thread" in proc.stderr,
    }


def static_verdicts(root):
    """静态台账：{码: {"declared_at": …, "verdict": …}}，verdict 直接用形态 5 的判定。"""
    units, skipped = ha.collect_units(root)
    if skipped:
        raise SystemExit(f"源码树有 {len(skipped)} 个文件没能解析，静态栏不可用：{skipped[:3]}")
    indexes = {u.rel: ha.classify_refs(u) for u in units}
    _findings, _skipped, stats = ha.shape5(units, indexes, ha.string_literal_index(units))
    return {x["code"]: {"declared_at": x["declared_at"], "verdict": x["verdict"]}
            for x in stats["ledger"]}


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="拒绝路径实测（形态 6）")
    ap.add_argument("--root", required=True, help="与运行的字节码对应的源码树")
    ap.add_argument("--classpath", required=True, help="产品入口的运行期 classpath（分号分隔）")
    ap.add_argument("--host", required=True, help="宿主目标 jar（真实 1.20.1 客户端 jar）")
    ap.add_argument("--jars", default=None, help="制品目录或单个 jar")
    ap.add_argument("--ledger", default=None, help="语料台账 json（每条形如 {\"path\": 路径}），与 --jars 二选一")
    ap.add_argument("--java", default=DEFAULT_JAVA)
    ap.add_argument("--timeout", type=int, default=600)
    ap.add_argument("--out", default=None)
    args = ap.parse_args(argv)

    if args.ledger:
        with open(args.ledger, encoding="utf-8") as fh:
            entries = json.load(fh)
        jars = [e["path"] for e in entries]
        missing = [j for j in jars if not os.path.exists(j)]
        if missing:
            raise SystemExit(f"台账里有 {len(missing)} 个制品不存在，先查语料：{missing[:3]}")
    elif args.jars:
        jars = ([os.path.join(args.jars, f) for f in sorted(os.listdir(args.jars)) if f.endswith(".jar")]
                if os.path.isdir(args.jars) else [args.jars])
    else:
        raise SystemExit("--jars 与 --ledger 必须给一个")
    if not jars:
        raise SystemExit("没有可跑的 .jar")

    runs = [run_one(args.java, args.classpath, args.root, args.host, jar, args.timeout) for jar in jars]
    ledger = static_verdicts(args.root)

    measured = collections.Counter()
    clauses = collections.defaultdict(set)
    for r in runs:
        for code in r["codes"]:
            measured[code] += 1
        for c in r["clauses"]:
            for code in r["codes"]:
                clauses[code].add(c)

    rows = []
    for code in sorted(measured):
        entry = ledger.get(code) or {}
        rows.append({
            "code": code,
            "artifacts": measured[code],
            "declared_at": entry.get("declared_at"),
            "static_verdict": (entry.get("verdict") or "static-missing"),
            "clauses": sorted(clauses[code]),
        })

    # 产品的判决行只有两种：`PASS` 与 `REFUSED`。两者都没有 = 这次运行没到判决那一步。
    not_running = [r["jar"] for r in runs if r["verdict"] not in ("REFUSED", "PASS")]
    failed_runs = [r["jar"] for r in runs if r["exception_in_stream"]]

    report = {
        "host": args.host,
        "jars": len(runs),
        "exit_codes": dict(collections.Counter(str(r["exit"]) for r in runs)),
        "pass_clean": [r["jar"] for r in runs if r["verdict"] == "PASS"],
        "refused": [r["jar"] for r in runs if r["verdict"] == "REFUSED"],
        "not_running": not_running,
        "crashed": failed_runs,
        "measured_codes": rows,
        "measured_not_in_table": [x for x in rows if x["declared_at"] is None],
        "measured_but_static_dead": [x for x in rows
                                     if x["static_verdict"] in ("declared-only", "const-only")],
        "never_measured": sorted(k for k in ledger if k not in measured),
        "runs": runs,
    }

    print("\n逐件判决：")
    for r in runs:
        codes = ",".join(r["codes"]) or "-"
        print(f"  {r['jar'][:52]:<52} {r['verdict'] or '（无判决行）':<10} {codes}")

    print(f"\n制品 {len(runs)} 件；退出码 {report['exit_codes']}")
    print(f"  PASS {len(report['pass_clean'])} 件：{', '.join(report['pass_clean']) or '无'}")
    print(f"  REFUSED {len(report['refused'])} 件")
    if not_running:
        print(f"  **没跑起来（无判决行，退出码不作数）** {len(not_running)} 件：{', '.join(not_running)}")
    if failed_runs:
        print(f"  **崩溃（Exception in thread）** {len(failed_runs)} 件：{', '.join(failed_runs)}")
    print(f"\n实测产出的码 {len(rows)} 个：")
    for x in rows:
        where = x["declared_at"] or "**码表里没有**"
        print(f"  {x['code']:<44} x{x['artifacts']:<3} {x['static_verdict']:<14} {where}")
    if report["measured_not_in_table"]:
        print(f"\n**实测在用、码表里没有的码 {len(report['measured_not_in_table'])} 个**："
              + ", ".join(x["code"] for x in report["measured_not_in_table"]))
    if report["measured_but_static_dead"]:
        print("**实测产出、但静态台账说「从不产出」的码（静态判据错，不是缺口）**："
              + ", ".join(x["code"] for x in report["measured_but_static_dead"]))

    if args.out:
        os.makedirs(args.out, exist_ok=True)
        path = os.path.join(args.out, "runtime-codes.json")
        with open(path, "w", encoding="utf-8") as fh:
            json.dump(report, fh, ensure_ascii=False, indent=1)
        print(f"\n报告：{path}")
    return 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())
