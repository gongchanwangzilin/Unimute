"""前后对照：同一批语料、同一套夹具，两次运行的判决差异。

用途固定——产品改了某个判定（例如把 `java` / `fabric` 这类虚拟依赖算作宿主提供），
要用**同一批制品**给出「哪几件从 REFUSED 变 PASS、哪几件的码变了」。不接受「我这边跑过了」这种转述。

输入是两次 `runtime_codes.py --out` 产出的 `runtime-codes.json`：

  python tools/audit/compare_runs.py --before old/runtime-codes.json --after new/runtime-codes.json

输出三栏：变好的（REFUSED → PASS）、变坏的（PASS → REFUSED）、码变了的（仍 REFUSED 但码不同）。
`--strict` 下只要有「变坏」就以 1 退出——判决不许悄悄退化。
"""
import argparse
import json
import sys


def load(path):
    with open(path, encoding="utf-8") as fh:
        report = json.load(fh)
    runs = {r["jar"]: r for r in report["runs"]}
    return report, runs


def codes_of(run):
    return tuple(sorted(run.get("codes") or ()))


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="两次语料运行的判决对照")
    ap.add_argument("--before", required=True)
    ap.add_argument("--after", required=True)
    ap.add_argument("--strict", action="store_true", help="出现 PASS → REFUSED 时以 1 退出")
    ap.add_argument("--detail", action="store_true", help="打印码变化的原始 detail")
    args = ap.parse_args(argv)

    rb, before = load(args.before)
    ra, after = load(args.after)

    only_before = sorted(set(before) - set(after))
    only_after = sorted(set(after) - set(before))

    improved, regressed, changed, same = [], [], [], 0
    for jar in sorted(set(before) & set(after)):
        vb, va = before[jar].get("verdict"), after[jar].get("verdict")
        cb, ca = codes_of(before[jar]), codes_of(after[jar])
        if vb == "REFUSED" and va == "PASS":
            improved.append((jar, cb))
        elif vb == "PASS" and va == "REFUSED":
            regressed.append((jar, ca))
        elif cb != ca:
            changed.append((jar, cb, ca))
        else:
            same += 1

    print(f"对照：前 {len(before)} 件 / 后 {len(after)} 件；判决与码完全没变的 {same} 件")
    if only_before:
        print(f"只在「前」出现（语料变了？）{len(only_before)} 件：{', '.join(only_before[:6])}")
    if only_after:
        print(f"只在「后」出现（语料变了？）{len(only_after)} 件：{', '.join(only_after[:6])}")

    print(f"\n变好（REFUSED → PASS）{len(improved)} 件：")
    for jar, cb in improved:
        print(f"  {jar:<52} 原码 {', '.join(cb)}")

    print(f"\n变坏（PASS → REFUSED）{len(regressed)} 件：")
    for jar, ca in regressed:
        print(f"  {jar:<52} 新码 {', '.join(ca)}")

    print(f"\n仍拒绝但码变了 {len(changed)} 件：")
    for jar, cb, ca in changed:
        print(f"  {jar:<52} {', '.join(cb)} → {', '.join(ca)}")
        if args.detail:
            for code, det in (after[jar].get("details") or {}).items():
                if code in ca:
                    print(f"         {code} :: {det['detail'][:180]}")

    print(f"\n合计：变好 {len(improved)} / 变坏 {len(regressed)} / 码变 {len(changed)} / 未变 {same}")
    if args.strict and regressed:
        print("FAIL: 出现 PASS → REFUSED，判决退化")
        return 1
    return 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())
