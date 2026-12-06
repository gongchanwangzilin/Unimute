#!/usr/bin/env bash
# 落地一份 official→intermediary 的 Tiny v2 映射表，给沙箱启动用（`-Dunimute.mappings=<文件>`）。
#
# 为什么需要它：宿主按 intermediary（`class_*` / `method_*`）认游戏类，原版 jar 里是 official 名。
# 没有这张表，接缝按 `MAPPINGS_ABSENT` 拒绝——run 46710253653 的判决行就是
# `verdict=REFUSED … refusal=MAPPINGS_ABSENT`，客户端还没进到主循环。
#
# 表从哪来：Fabric 官方发布的 intermediary 构件（`net.fabricmc:intermediary:<MC 版本>`），
# 里面就是 `mappings/mappings.tiny`。**只取这一个条目**：那个 jar 不进任何 classpath、不当入口、
# 不承担加载职责——它是数据，不是加载器（唯一主导原则）。取不到就带码拒，不拿别的东西顶上。
#
# 完整性：先取同目录的 `.sha1`，下载后核对；再核对 jar 内条目存在且非空。
#
# 用法：
#   bash scripts/fetch-mappings.sh --meta <meta 目录> [--version 1.20.1] [--out <文件>] [--refresh]
# 输出：`MAPPINGS ok version=… jar_sha1=… out=… bytes=… lines=…`；失败即 `MAPPINGS_FAILED kind=… …` 退出 3。
set -uo pipefail

PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python（用 PYTHON 指一个）" >&2; exit 2; }

exec "$PY" - "$@" <<'PYTHON'
import hashlib, io, os, sys, urllib.request, zipfile

MAVEN = "https://maven.fabricmc.net/net/fabricmc/intermediary"
ENTRY = "mappings/mappings.tiny"
USAGE = "用法: fetch-mappings.sh --meta <meta 目录> [--version 1.20.1] [--out <文件>] [--refresh]"


def fail(kind, detail, url=""):
    print("MAPPINGS_FAILED kind=%s%s %s" % (kind, (" url=" + url) if url else "", detail))
    sys.exit(3)


def parse(argv):
    options = {"meta": None, "version": "1.20.1", "out": None, "refresh": False}
    position = 0
    while position < len(argv):
        token = argv[position]
        if token == "--meta" and position + 1 < len(argv):
            options["meta"] = argv[position + 1]; position += 2
        elif token == "--version" and position + 1 < len(argv):
            options["version"] = argv[position + 1]; position += 2
        elif token == "--out" and position + 1 < len(argv):
            options["out"] = argv[position + 1]; position += 2
        elif token == "--refresh":
            options["refresh"] = True; position += 1
        else:
            print(USAGE)
            sys.exit(2)
    if not options["meta"]:
        print(USAGE)
        sys.exit(2)
    return options


def fetch(url, target):
    request = urllib.request.Request(url, headers={"User-Agent": "unimute-mappings/1"})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            payload = response.read()
    except Exception as problem:                 # 网络层错误：URL + 原因一起报，不吞
        fail("download", repr(problem), url)
    os.makedirs(os.path.dirname(target) or ".", exist_ok=True)
    temporary = target + ".part"
    with open(temporary, "wb") as handle:
        handle.write(payload)
    os.replace(temporary, target)
    return payload


def main():
    options = parse(sys.argv[1:])
    version = options["version"]
    out = options["out"] or os.path.join(options["meta"], "mappings", "mappings.tiny")
    if os.path.isfile(out) and not options["refresh"]:
        with open(out, "rb") as handle:
            head = handle.readline()
        if not head.startswith(b"tiny"):
            fail("cached", "已存在的表不是 Tiny v2（首行 %r）：%s" % (head[:20], out))
        size = os.path.getsize(out)
        with open(out, "rb") as handle:
            lines = sum(1 for _ in handle)
        print("MAPPINGS ok version=%s cached=true out=%s bytes=%d lines=%d" % (version, out, size, lines))
        return

    jar_url = "%s/%s/intermediary-%s-v2.jar" % (MAVEN, version, version)
    sha_url = jar_url + ".sha1"
    declared = fetch(sha_url, os.path.join(options["meta"], "mappings", "intermediary-%s.jar.sha1" % version))
    payload = fetch(jar_url, os.path.join(options["meta"], "mappings", "intermediary-%s-v2.jar" % version))
    actual = hashlib.sha1(payload).hexdigest()
    expected = declared.decode("utf-8", "replace").split()[0].strip()
    if actual != expected:
        fail("sha1", "构件期望 %s，实际 %s" % (expected, actual), jar_url)

    archive = os.path.join(options["meta"], "mappings", "intermediary-%s-v2.jar" % version)
    with zipfile.ZipFile(archive) as bundle:
        if ENTRY not in bundle.namelist():
            fail("entry", "构件里没有 %s（条目数 %d）" % (ENTRY, len(bundle.namelist())), jar_url)
        data = bundle.read(ENTRY)
    if not data.startswith(b"tiny") or len(data) < 1024:
        fail("shape", "取出来的表不是 Tiny v2 或过小（%d 字节）" % len(data), jar_url)
    os.makedirs(os.path.dirname(out) or ".", exist_ok=True)
    with open(out, "wb") as handle:
        handle.write(data)
    lines = data.count(b"\n") + 1
    print("MAPPINGS ok version=%s cached=false jar_sha1=%s out=%s bytes=%d lines=%d"
          % (version, actual, out, len(data), lines))


main()
PYTHON
