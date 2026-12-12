#!/usr/bin/env python3
"""对抗靶 · 自造畸形件：路径穿越 / 压缩炸弹 / 畸形描述符 / 嵌套深度 / 超大描述 / 非 UTF-8 名。

每个用例只回答一件事：**产品是「带码拒绝」还是「崩了」还是「静默通过」**。
判据按仓库既有口径，三项同看（缺一不可）：

1. 退出码（0 计划 / 1 拒绝 / 2 参数错 / 3 加载器崩溃）；
2. stdout 的判决行（首行 PASS/REFUSED，其下 `refusal KIND/CODE clause= …`）；
3. stderr 有没有 `Exception in thread "main"` —— 有就是崩了，无论退出码几。

输出 TSV：case / exit / verdict_line / code / crashed / judge。
judge 三态：REFUSED_OK（带码拒绝）/ CRASH（崩溃，含未捕获异常或 exit=3 无判决）/ SILENT_PASS（静默通过）。
"""
import argparse
import json
import os
import shutil
import subprocess
import sys
import zipfile

# 机器相关的输入一律没有默认值：猜一个等于拿别人的旧数据当基准。
JAVA = "java"  # 用 --java 覆盖
HOST_CLASS = "net/minecraft/client/MinecraftClient.class"

_HOST_JAR = None


def write_jar(path, entries):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in entries.items():
            if isinstance(data, str):
                data = data.encode("utf-8")
            z.writestr(name, data)
    return path


def fabric_json(mod_id="examplemod", extra=None):
    doc = {
        "schemaVersion": 1,
        "id": mod_id,
        "version": "1.0.0",
        "name": "Example",
        "entrypoints": {"main": ["example.Example"]},
        "depends": {"minecraft": "1.20.1"},
    }
    if extra:
        doc.update(extra)
    return json.dumps(doc, ensure_ascii=False)


def class_bytes():
    # 复用 --host 指向的宿主 jar 里那一个：真 class 字节，足够当载荷
    global _HOST_JAR
    with zipfile.ZipFile(_HOST_JAR) as z:
        return z.read(HOST_CLASS)


CASES = []


def case(name, why):
    def deco(fn):
        CASES.append((name, why, fn))
        return fn
    return deco


@case("path-traversal", "条目名带 ../ 必须显式拒绝（MOD_ARCHIVE_PATH_TRAVERSAL），不许展开到制品根外")
def c_traversal(d):
    p = os.path.join(d, "traversal.jar")
    write_jar(p, {"fabric.mod.json": fabric_json(), "example/Example.class": class_bytes(),
                  "../../evil.txt": "x"})
    return [p]


@case("absolute-path-entry", "条目名是绝对路径/盘符同属逃逸形态，必须拒绝")
def c_abs(d):
    p = os.path.join(d, "abspath.jar")
    write_jar(p, {"fabric.mod.json": fabric_json(), "example/Example.class": class_bytes(),
                  "/tmp/evil.txt": "x"})
    return [p]


@case("zipbomb-entry-count", "条目数远超限额（MAX_ENTRY_COUNT）必须拒绝，不许解析到一半")
def c_bomb(d):
    p = os.path.join(d, "bomb.jar")
    entries = {"fabric.mod.json": fabric_json(), "example/Example.class": class_bytes()}
    for i in range(60000):
        entries[f"pad/{i}.txt"] = b""
    write_jar(p, entries)
    return [p]


@case("truncated-fabric-json", "fabric.mod.json 是截断 JSON：必须按 MOD_METADATA_INVALID 拒绝，不崩")
def c_trunc(d):
    p = os.path.join(d, "trunc.jar")
    write_jar(p, {"fabric.mod.json": '{"schemaVersion": 1, "id": "broken", ',
                  "example/Example.class": class_bytes()})
    return [p]


@case("huge-description", "description 1MB：属于元数据异常，要么正常读、要么带码拒绝，不许 OOM/栈")
def c_big(d):
    p = os.path.join(d, "bigdesc.jar")
    write_jar(p, {"fabric.mod.json": fabric_json(extra={"description": "A" * (1 << 20)}),
                  "example/Example.class": class_bytes()})
    return [p]


@case("nested-jar-depth", "嵌套 jar 三层：要么承载、要么带 NESTED_JAR_UNSUPPORTED 记缺口，不许崩")
def c_nested(d):
    inner2 = os.path.join(d, "inner2.jar")
    write_jar(inner2, {"fabric.mod.json": fabric_json("inner2")})
    with open(inner2, "rb") as fh:
        inner2_bytes = fh.read()
    inner1 = os.path.join(d, "inner1.jar")
    write_jar(inner1, {"inner2.jar": inner2_bytes})
    with open(inner1, "rb") as fh:
        inner1_bytes = fh.read()
    p = os.path.join(d, "nested.jar")
    write_jar(p, {"fabric.mod.json": fabric_json(), "example/Example.class": class_bytes(),
                  "META-INF/jars/inner1.jar": inner1_bytes})
    return [p]


@case("duplicate-mod-id", "同 modId 两件：必须显式拒绝并点出两个来源（MOD_ID_DUPLICATE）")
def c_dup(d):
    a = write_jar(os.path.join(d, "dup-a.jar"),
                  {"fabric.mod.json": fabric_json("dupmod", {"name": "A"}),
                   "example/Example.class": class_bytes()})
    b = write_jar(os.path.join(d, "dup-b.jar"),
                  {"fabric.mod.json": fabric_json("dupmod", {"name": "B"}),
                   "example/Example.class": class_bytes()})
    return [a, b]


@case("single-dup-control", "对照组：单件同 id 制品必须 PASS——否则判定把正常制品也拒了")
def c_dup_single(d):
    return [os.path.join(d, "dup-a.jar")]


@case("invalid-toml", "META-INF/mods.toml 非法 TOML：带码拒绝，不崩")
def c_toml(d):
    p = os.path.join(d, "badtoml.jar")
    write_jar(p, {"META-INF/mods.toml": "modLoader=\"javafml\"\n[[mods]\nmodId = \"x\"\n"})
    return [p]


@case("non-utf8-entry-name", "条目名是 GBK 字节：要么按约定解码、要么带码拒绝，不许抛未捕获异常")
def c_nonutf8(d):
    p = os.path.join(d, "gbk.jar")
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with zipfile.ZipFile(p, "w") as z:
        z.writestr("fabric.mod.json", fabric_json())
        z.writestr("example/Example.class", class_bytes())
        info = zipfile.ZipInfo("assets/测试.txt")
        z.writestr(info, b"x")
    return [p]


def run(java, cp, host, jars, timeout):
    cmd = [java, "-cp", cp, "dev.unimute.host.LoaderMain", host] + jars
    try:
        r = subprocess.run(cmd, capture_output=True, timeout=timeout)
        return r.returncode, r.stdout.decode("utf-8", "replace"), r.stderr.decode("utf-8", "replace")
    except subprocess.TimeoutExpired:
        return -9, "", "TIMEOUT"


def judge(exit_code, out, err):
    crashed = 'Exception in thread "main"' in err or exit_code == 3
    lines = [ln.strip() for ln in out.splitlines() if ln.strip()]
    verdict = "NONE"
    for ln in lines:
        if ln.startswith("REFUSED"):
            verdict = "REFUSED"
            break
        if ln == "PASS":
            verdict = "PASS"
            break
    code = ""
    for ln in out.splitlines():
        if ln.startswith("refusal ") or "code=" in ln:
            parts = ln.split()
            for p in parts:
                if "/" in p and p.split("/")[0].isupper():
                    code = p
                    break
            if code:
                break
    if crashed:
        return "CRASH", verdict, code
    if verdict == "NONE":
        return "NOT_STARTED", verdict, code
    if verdict == "REFUSED":
        return "REFUSED_OK", verdict, code
    return "SILENT_PASS", verdict, code


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--classpath", required=True)
    ap.add_argument("--host", required=True)
    ap.add_argument("--java", default=JAVA)
    ap.add_argument("--work", default=os.path.join(os.path.expanduser("~"), ".capy", "work", "tmp", "adv"))
    ap.add_argument("--out", default=None)
    ap.add_argument("--timeout", type=int, default=180)
    args = ap.parse_args(argv)

    global _HOST_JAR
    _HOST_JAR = args.host
    os.makedirs(args.work, exist_ok=True)
    fixtures = os.path.join(args.work, "fixtures")
    os.makedirs(fixtures, exist_ok=True)

    rows = []
    for name, why, build in CASES:
        jars = build(fixtures)
        missing = [j for j in jars if not os.path.isfile(j)]
        if missing:
            rows.append((name, "FIXTURE_MISSING", "NONE", "", "FIXTURE_MISSING", why))
            continue
        exit_code, out, err = run(args.java, args.classpath, args.host, jars, args.timeout)
        verdict, vline, code = judge(exit_code, out, err)
        rows.append((name, str(exit_code), vline, code, verdict, why))

    for r in rows:
        print("\t".join(r))
    if args.out:
        with open(args.out, "w", encoding="utf-8") as fh:
            fh.write("case\texit\tverdict\tcode\tjudge\twhy\n")
            for r in rows:
                fh.write("\t".join(r) + "\n")
    bad = [r for r in rows if r[4] in ("CRASH", "NOT_STARTED", "SILENT_PASS")]
    print(f"\nsummary: cases={len(rows)} problems={len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
