#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""按语料台账逐件跑一遍**产品路**，把每件的判决与台账原样留下来。

只读：本脚本不构建、不碰 git、不写仓库；它消费的是别人（CI）编好的 boot jar 与
宿主输入（映射表 / version json / 宿主 jar），把每件制品的 stdout 存成
`<out>/raw/<file>.txt`，再出一张 `run.tsv`（group/artifact/rc/verdict/first_code）。

为什么必须由这个脚本跑，而不是手工 `java …` 一条条敲：
`declared == carried + refused` 里的后两项只能从**产品路**取。编译器版本、映射表、
宿主 jar 三者任一不同，carried 就不是同一批数；所以开头三条自证（tree.sha / boot.jar
sha256 / mappings sha256 / host-jar sha256）必须落在同一份 `run.tsv` 旁边。

机器相关的输入没有默认值（映射表、version json、库、宿主 jar、语料台账都在各人的
`~/.capy/work` 下，猜一个默认路径等于拿别人的旧数据当基准）。用环境变量或命令行给：

    UNIMUTE_MC_MAPPINGS  UNIMUTE_MC_VERSION_JSON  UNIMUTE_MC_HOST_JAR
    UNIMUTE_BOOT_JAR     UNIMUTE_CORPUS_LEDGER    UNIMUTE_JAVA

退出码：0=全部跑完并出了表；2=输入缺失；3=自证失败（同一批数不可用）。
"""

import argparse
import csv
import hashlib
import os
import subprocess
import sys

EXIT_OK = 0
EXIT_INPUT = 2
EXIT_PROOF = 3


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def die(code, message):
    sys.stderr.write("错误: " + message + "\n")
    sys.exit(code)


def read_ledger(path):
    with open(path, encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f, delimiter="\t"))


def local_of(row):
    return (row.get("local_path") or "").replace("\\", "/")


def verdict_of(text):
    """判决行只在 stdout；找不到判决行一律记 NOT_STARTED。

    **两条轴分开读**，不许折成一个值：

      load  —— 制品级的 `PASS <jar> mods=…` / `REFUSED <jar> code=…`：这一件有没有进运行期；
      run   —— 运行级（整批收尾）的 `RUN-REFUSED` / 裸 `REFUSED` / `REFUSED code=…`：
               这一次运行最后有没有被拒（仲裁要玩家裁决、`--strict`、缺口中止都落这一档）。

    实测 `embeddium`：先 `PASS embeddium…mods=embeddium,rubidium`（制品进了运行期、两个 mod 都注册了），
    再 `REFUSED code=UI_LAUNCH_CHOICE_UNAVAILABLE subject=render-backend`（运行级：仲裁要玩家挑边，
    我们没有界面）。**按首行读会把「运行被拒」读成「通过」；折成一个值会把「进了运行期」读成「没进」。**
    两条轴各自都要能报，所以这里返回两个值。

    见到 `Exception in thread "main"` 或 `[INTERNAL_DEFECT]` 一律 CRASHED——它既不是 load 失败
    也不是 run 被拒，是加载器自己崩了，无论退出码几。
    """
    lines = text.splitlines()
    if any('Exception in thread "main"' in line for line in lines):
        return "CRASHED", "INTERNAL", "?", "?"
    for line in lines:
        if "[INTERNAL_DEFECT]" in line:
            return "CRASHED", "INTERNAL_DEFECT", "?", "?"

    load, load_code = "NONE", ""
    run, run_code = "NONE", ""
    pending = ""
    for line in lines:
        if line.startswith("PASS "):
            load = "PASS"
        elif line.startswith("REFUSED ") and len(line.split()) > 1 and not line.split()[1].endswith(":"):
            # `REFUSED <jar> code=…`：制品级
            load = "REFUSED"
            for token in line.split():
                if token.startswith("code="):
                    load_code = token[len("code="):]
        elif line.startswith("RUN-REFUSED") or line.strip() == "REFUSED"                 or (line.startswith("REFUSED code=")):
            run = "REFUSED"
            for token in line.split():
                if token.startswith("code="):
                    run_code = token[len("code="):]
        elif line.startswith("refusal "):
            pending = line[len("refusal "):].split(" ", 1)[0].split("/")[-1]

    if run == "REFUSED" and not run_code:
        # 运行级的裸 REFUSED 常常不带码，码在它旁边那条 `refusal 桶/码` 上。
        run_code = pending
    if load == "PASS" and run == "REFUSED":
        return "PASS_THEN_RUN_REFUSED", run_code, load, run
    if load == "REFUSED":
        return "REFUSED", load_code or run_code, load, run
    if load == "PASS":
        return "PASS", "", load, run
    if run == "REFUSED":
        return "REFUSED", run_code, load, run
    return "NOT_STARTED", "", load, run


def verdict_count(text):
    """判决行有几条：>1 说明这件在同一次运行里被判过不止一次，读表的人要知道。"""
    return sum(1 for line in text.splitlines()
               if line.startswith("PASS ") or line.startswith("REFUSED"))


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--ledger", default=os.environ.get("UNIMUTE_CORPUS_LEDGER"))
    ap.add_argument("--out", default=os.environ.get("UNIMUTE_OUT"))
    ap.add_argument("--boot", default=os.environ.get("UNIMUTE_BOOT_JAR"))
    ap.add_argument("--mappings", default=os.environ.get("UNIMUTE_MC_MAPPINGS"))
    ap.add_argument("--version-json", default=os.environ.get("UNIMUTE_MC_VERSION_JSON"))
    ap.add_argument("--host-jar", default=os.environ.get("UNIMUTE_MC_HOST_JAR"))
    ap.add_argument("--java", default=os.environ.get("UNIMUTE_JAVA", "java"))
    ap.add_argument("--repo", default=os.environ.get("UNIMUTE_REPO_ROOT"))
    ap.add_argument("--only", default="")
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--force", action="store_true")
    ap.add_argument("--reparse", action="store_true",
                    help="只从已有 raw/ 重算 run.tsv，不起 JVM（判决口径变了就跑它）")
    args = ap.parse_args(argv)

    for name, value in (
        ("--ledger", args.ledger),
        ("--boot", args.boot),
        ("--mappings", args.mappings),
        ("--version-json", args.version_json),
        ("--host-jar", args.host_jar),
    ):
        if not value:
            die(EXIT_INPUT, "缺少 " + name + "（或用同名环境变量给）")
        if not os.path.isfile(value):
            die(EXIT_INPUT, name + " 指向的不是文件: " + value)
    if not args.out:
        die(EXIT_INPUT, "缺少 --out（输出目录）")
    # 映射表必须是 Tiny v2 的**文本**（或者能直接读的那种），不能是 `…-v2.jar`：
    # 传一个 jar 进去，产品在读映射那一步会以「invalid/unsupported mapping format」
    # 崩掉，而那个崩在报表上长得像「模组让加载器崩了」。实测踩过一次：
    # 4 件 + 两件本地探针全部同一条 INTERNAL_DEFECT，根因是命令行给错了输入形态。
    with open(args.mappings, "rb") as f:
        head = f.read(4)
    if head[:2] == b"PK":
        die(EXIT_INPUT, "映射表是 zip/jar（%s）：--mappings 要的是 Tiny v2 文本，"
                        "先把 jar 里的 mappings/mappings.tiny 解出来再传"
                        % args.mappings)

    raw_dir = os.path.join(args.out, "raw")
    os.makedirs(raw_dir, exist_ok=True)

    rows = read_ledger(args.ledger)
    if args.only:
        rows = [r for r in rows if args.only.lower() in (r.get("filename") or "").lower()]
    if args.limit:
        rows = rows[:args.limit]
    present = [r for r in rows if os.path.isfile(local_of(r))]
    missing = [r for r in rows if not os.path.isfile(local_of(r))]

    tree_sha, dirty = "unknown", "?"
    if args.repo:
        try:
            tree_sha = subprocess.run(
                ["git", "-C", args.repo, "rev-parse", "--short=9", "HEAD"],
                capture_output=True, text=True, check=True).stdout.strip()
            status = subprocess.run(
                ["git", "-C", args.repo, "status", "--porcelain"],
                capture_output=True, text=True, check=True).stdout
            dirty = str(len([line for line in status.splitlines() if line.strip()]))
        except Exception as exc:  # git 不在或不是仓库：树 sha 就说不出来，直接失败
            die(EXIT_PROOF, "取不到 tree.sha（" + args.repo + "）: " + str(exc))

    print("tree.sha=%s dirty.files=%s" % (tree_sha, dirty))
    print("boot.jar=%s sha256=%s" % (args.boot, sha256(args.boot)))
    print("mappings=%s sha256=%s" % (args.mappings, sha256(args.mappings)))
    print("version-json=%s sha256=%s" % (args.version_json, sha256(args.version_json)))
    print("host-jar=%s sha256=%s" % (args.host_jar, sha256(args.host_jar)))
    print("artifacts=%d present=%d missing=%d" % (len(rows), len(present), len(missing)))
    if not present:
        die(EXIT_INPUT, "本地一件制品都没有：台账路径与本机不符")

    if args.reparse:
        # 重算判决时把上一版 run.tsv 的 rc 带过来：rc 是原始输出的一部分，别让重算把它丢了。
        old_rc = {}
        old_path = os.path.join(args.out, "run.tsv")
        if os.path.isfile(old_path):
            with open(old_path, encoding="utf-8", newline="") as f:
                old_rc = {r["artifact"]: r.get("rc", "?") for r in csv.DictReader(f, delimiter="	")}
        run_rows = []
        for row in present:
            name = row["filename"]
            tag = "".join(c if (c.isalnum() or c in "._-+") else "_" for c in name)
            raw_path = os.path.join(raw_dir, tag + ".txt")
            if not os.path.exists(raw_path):
                continue
            with open(raw_path, encoding="utf-8", errors="replace") as f:
                text = f.read()
            verdict, first, load, run = verdict_of(text)
            run_rows.append({"group": row.get("group", ""), "artifact": name,
                             "rc": old_rc.get(name, "?"), "verdict": verdict, "first_code": first,
                             "load": load, "run": run,
                             "verdict_lines": verdict_count(text), "raw": raw_path})
        with open(os.path.join(args.out, "run.tsv"), "w", encoding="utf-8", newline="") as f:
            w = csv.DictWriter(f, fieldnames=["group", "artifact", "rc", "verdict", "first_code",
                                              "load", "run", "verdict_lines", "raw"],
                               delimiter=chr(9), lineterminator=chr(10))
            w.writeheader()
            w.writerows(run_rows)
        counts = {}
        for r in run_rows:
            counts[r["verdict"]] = counts.get(r["verdict"], 0) + 1
        print("reparse verdicts " + " ".join("%s=%d" % kv for kv in sorted(counts.items())))
        return EXIT_OK

    run_rows = []
    for index, row in enumerate(present, 1):
        name = row["filename"]
        path = local_of(row)
        tag = "".join(c if (c.isalnum() or c in "._-+") else "_" for c in name)
        raw_path = os.path.join(raw_dir, tag + ".txt")
        if os.path.exists(raw_path) and not args.force:
            # 同一件已经跑过：不覆盖。判决表按「树 sha + 跑法 + 映射表指纹」锚定，
            # 换树就要换输出目录——拿旧输出当新证据是本项目反复踩过的坑。
            with open(raw_path, encoding="utf-8", errors="replace") as f:
                text = f.read()
            rc = 0
            print("[%d/%d] artifact=%s rc=reused verdict=%s first=%s" % (
                index, len(present), name, verdict_of(text)[0], verdict_of(text)[1]))
        else:
            cmd = [args.java, "-Xmx2g", "-Dfile.encoding=UTF-8",
                   "-Dstdout.encoding=UTF-8", "-cp", args.boot,
                   "dev.unimute.host.LoaderMain", "--run",
                   "--mappings", args.mappings, "--version-json", args.version_json,
                   args.host_jar, path]
            proc = subprocess.run(cmd, capture_output=True)
            text = (proc.stdout or b"").decode("utf-8", "replace") + \
                   (proc.stderr or b"").decode("utf-8", "replace")
            with open(raw_path, "w", encoding="utf-8") as f:
                f.write(text)
            rc = proc.returncode
            verdict, first, _load, _run = verdict_of(text)
            print("[%d/%d] artifact=%s rc=%d verdict=%s first=%s" % (
                index, len(present), name, rc, verdict, first))
        verdict, first, load, run = verdict_of(text)
        run_rows.append({
            "group": row.get("group", ""), "artifact": name, "rc": rc,
            "verdict": verdict, "first_code": first,
            "load": load, "run": run,
            "verdict_lines": verdict_count(text), "raw": raw_path,
        })

    with open(os.path.join(args.out, "run.tsv"), "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=["group", "artifact", "rc", "verdict", "first_code",
                                          "load", "run", "verdict_lines", "raw"],
                           delimiter="\t", lineterminator="\n")
        w.writeheader()
        w.writerows(run_rows)

    counts = {}
    for r in run_rows:
        counts[r["verdict"]] = counts.get(r["verdict"], 0) + 1
    print("verdicts " + " ".join("%s=%d" % kv for kv in sorted(counts.items())))
    if missing:
        print("missing " + " ".join(r["filename"] for r in missing))
    return EXIT_OK


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
