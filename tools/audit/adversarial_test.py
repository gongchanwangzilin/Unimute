"""形态 7：对抗靶 —— 造出「应该被拒绝」的真实制品，跑一遍，验它真的拒绝且证据完整。

静态审计说「这个码零产出」只是嫌疑；这里把它做成可复现的靶子：造一件能触发该路径的制品，
喂给产品入口，看它到底拒绝没有、拒绝理由里有没有那两个来源。

三件夹具（全部在临时目录里现造，不进仓库）：

  dup-a.jar / dup-b.jar   两个制品声明同一个 mod id —— 用户明令「模组 id 重名 → 显式拒绝 + 停止 + 显示」；
  mixin-empty.jar         声明了 mixin 配置，配置里零个 mixin 类 —— 「声明面与承载面对不上」的假通过。

每个用例都写明期望。**靶红不是脚本坏了，是产品还没做到**：这条命令的退出码就是「要求的拒绝路径存在吗」。
对照组（单件 dup-a）必须 PASS —— 否则说明判定把正常制品也拒了，那是误杀，比漏判更贵。

用法：
  python tools/audit/adversarial_test.py --classpath <运行期 cp> --host <客户端 jar> \
      [--work <夹具目录>] [--java <java.exe>]
"""
import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import zipfile

REFUSAL_LINE = re.compile(r"^refusal (\w+)/(\w+) clause=(\S+) subject=(\S+) detail=(.*)$")
DEFAULT_JAVA = ("D:/Minecraft/meta/java_versions/"
                "mojang-java-runtime-epsilon-windows-x64-b374544c680d/bin/java.exe")
DEFAULT_WORK = os.path.join(os.path.expanduser("~"), ".capy", "work", "adversarial")

CASES = [
    {
        "name": "同 mod id 的两件制品一起装载",
        "jars": ["dup-a.jar", "dup-b.jar"],
        "expect_code": "MOD_ID_DUPLICATE",
        "expect_detail": ["dup-a", "dup-b"],
        "why": "用户明令：模组 id 重名必须显式拒绝、停止、并显示两个来源",
    },
    {
        "name": "同一件制品单独装载（对照组，不得误杀）",
        "jars": ["dup-a.jar"],
        "expect_verdict": "PASS",
        "why": "同 id 判定只能在两个制品之间发生，单件装载必须通过",
    },
    {
        "name": "声明了 mixin 配置却零 mixin 类",
        "jars": ["mixin-empty.jar"],
        "expect_code": "MIXIN_DECLARATION_MISSING",
        "why": "声明面非空、承载面为空时放行，就是 PASS(clean) 假干净",
    },
]


def write_jar(path, entries):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as zf:
        for name, data in entries.items():
            zf.writestr(name, data)


def fabric_metadata(mod_id, extra=None):
    body = {"schemaVersion": 1, "id": mod_id, "version": "1.0.0", "name": mod_id}
    body.update(extra or {})
    return json.dumps(body, indent=2)


def build_fixtures(work):
    """三件夹具都是纯声明制品：转换期不需要主类，元数据齐全就能走到预检。"""
    write_jar(os.path.join(work, "dup-a.jar"), {
        "fabric.mod.json": fabric_metadata("dupmate", extra={"name": "Dup Mate A"}),
    })
    write_jar(os.path.join(work, "dup-b.jar"), {
        "fabric.mod.json": fabric_metadata("dupmate", extra={"name": "Dup Mate B"}),
    })
    write_jar(os.path.join(work, "mixin-empty.jar"), {
        "fabric.mod.json": fabric_metadata("zeromixin", extra={"mixins": ["zeromix.mixins.json"]}),
        "zeromix.mixins.json": json.dumps({"required": True, "package": "zeromod.mixin",
                                           "mixins": [], "client": [], "server": []}, indent=2),
    })


def run_case(java, classpath, root, host, work, jars, timeout):
    paths = [os.path.join(work, j) for j in jars]
    proc = subprocess.run(
        [java, "-Xmx3g", "-Dfile.encoding=UTF-8", f"-Dunimute.repoRoot={root}",
         "-cp", classpath, "dev.unimute.host.LoaderMain", host] + paths,
        capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)
    lines = proc.stdout.splitlines()
    refusals = []
    for line in lines:
        hit = REFUSAL_LINE.match(line.strip())
        if hit:
            refusals.append({"kind": hit.group(1), "code": hit.group(2), "clause": hit.group(3),
                             "subject": hit.group(4), "detail": hit.group(5)})
    return {
        "exit": proc.returncode,
        "verdict": (lines[0].strip() if lines else ""),
        "refusals": refusals,
        "stdout": proc.stdout,
        "stderr": proc.stderr,
    }


def judge(case, run):
    """返回 (通过?, 说明)。通过与否只看事实：判决行、码、证据里有没有两个来源。"""
    if run["verdict"] not in ("PASS", "REFUSED"):
        return False, f"没跑到判决（退出码 {run['exit']}，stdout 首行 {run['verdict']!r}）：退出码不作数"
    want_verdict = case.get("expect_verdict")
    if want_verdict:
        return ((run["verdict"] == want_verdict),
                f"期望 {want_verdict}，实得 {run['verdict']}"
                + (f"，拒绝码 {', '.join(r['code'] for r in run['refusals'])}" if run["refusals"] else ""))
    code = case["expect_code"]
    hit = next((r for r in run["refusals"] if r["code"] == code), None)
    if hit is None:
        got = ", ".join(sorted({r["code"] for r in run["refusals"]})) or "无拒绝"
        return False, f"期望拒绝码 {code}，实得 {got}（判决 {run['verdict']}）"
    missing = [needle for needle in case.get("expect_detail", []) if needle not in hit["detail"]]
    if missing:
        return False, f"拒绝理由缺少来源证据 {missing}；detail={hit['detail'][:160]}"
    return True, f"拒绝码 {code}，clause={hit['clause']}，detail 含 {case.get('expect_detail', [])}"


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="对抗靶（形态 7）")
    ap.add_argument("--classpath", required=True)
    ap.add_argument("--host", required=True)
    ap.add_argument("--root", default=None, help="unimute.repoRoot，默认用 classpath 里第一个存在的构建目录")
    ap.add_argument("--work", default=DEFAULT_WORK)
    ap.add_argument("--java", default=DEFAULT_JAVA)
    ap.add_argument("--timeout", type=int, default=600)
    ap.add_argument("--keep", action="store_true", help="保留夹具目录")
    args = ap.parse_args(argv)

    work = args.work
    if os.path.isdir(work):
        shutil.rmtree(work)
    os.makedirs(work, exist_ok=True)
    root = args.root or next((p for p in args.classpath.split(os.pathsep)
                              if p and "classes" in p), work)
    root = os.path.dirname(os.path.dirname(os.path.dirname(root))) if "classes" in root else root

    build_fixtures(work)
    failures = 0
    print(f"对抗靶：{len(CASES)} 个用例（夹具 {work}）\n")
    for case in CASES:
        run = run_case(args.java, args.classpath, root, args.host, work, case["jars"], args.timeout)
        ok, note = judge(case, run)
        failures += 0 if ok else 1
        print(f"  [{'PASS' if ok else 'FAIL'}] {case['name']}")
        print(f"         {note}")
        print(f"         为什么该这样：{case['why']}")
    print()
    if failures:
        print(f"FAIL: {failures} 个用例不成立——这是**产品缺口**（要求的拒绝路径不存在或证据不全），"
              "不是靶子坏了；修的是产品，不是这里。")
    else:
        print(f"PASS: {len(CASES)} 个用例全部成立。")
    if not args.keep:
        shutil.rmtree(work, ignore_errors=True)
    return 1 if failures else 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())
