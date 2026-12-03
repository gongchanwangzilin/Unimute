#!/usr/bin/env bash
# 备齐 1.20.1 语料（45 件），按 `scripts/corpus-1201.tsv` 里 pin 的 Modrinth 不可变版本 URL 取，
# 每件核两条哈希与字节数，然后写 `ledger.tsv`——`Corpus1201ProductionPathTest` 就按这份台账逐件取件。
#
# 为什么需要它：`Corpus1201ProductionPathTest#everyCorpus1201ArtifactStaysWithinItsRecordedBaseline`
# 在 CI 上从来没跑过，红在一句「台账必须存在，口径是「台账路径 + 件数 + 行号」：实际缺 …
# /corpus1201/ledger.tsv」。**红的是输入缺失，不是产品**——45 件一件都没有，用例读到的是 0 行。
#
# 唯一来源：Modrinth 的版本 URL（`cdn.modrinth.com/data/<project>/versions/<version>/<file>`）指向
# 不可变的版本文件，每个文件在 `/v2/version/<id>` 上登记 sha512 与字节数。**不从设备上的 r13 语料复制**
# 任何东西（那是本机状态，不进 CI），也不走任何镜像。
#
# 两条哈希、两个来源：
#   * `sha512` 由 Modrinth 的版本接口登记（注册表说什么）；
#   * `sha256` 由设备上对实物算出来的那一份（磁盘上是什么）。
# 下载后两条都核。一条对得上另一条对不上，也是红——那说明注册表与实物已经不是同一份了。
#
# 台账：`<into>/ledger.tsv`，表头 `filename → sha512 → sha256 → bytes → url → group → local_path`。
# 件数三处必须相等：manifest 行数、磁盘上的 jar 数、台账数据行数；不相等就带数失败，
# **不许多一件少一件静默过去**（用例的分母就是件数，虚报一件等于把通过率算错）。
#
# 用法：
#   bash scripts/fetch-mc-corpus.sh --into <目录> [--manifest scripts/corpus-1201.tsv] [--refresh]
#   bash scripts/fetch-mc-corpus.sh --fingerprint-only          # 只算缓存键（manifest 内容 sha1），不下载
# 输出：每件一行 `MC_CORPUS_ARTIFACT filename=… group=… path=… sha512=… actual=… sha256=… actual_sha256=… bytes=… state=downloaded|cached check=ok`，
#       末行 `MC_CORPUS ok count=… ledger=… rows=… fingerprint=… into=…`；
#       失败 `MC_CORPUS_FAILED kind=fetch|bytes|sha512|sha256|count|manifest|duplicate|usage …`，退出 3（用法错 2）。
set -uo pipefail

PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python（用 PYTHON 指一个）" >&2; exit 2; }

# python 是原生进程，MSYS 的 `/c/...` 它读成 `C:/c/...`；默认 manifest 的落点必须换成该平台的形态。
# 仓库根从这里传进去，不让 python 去猜：脚本是从 stdin 喂的，`__file__` 是 `<stdin>`，
# 拿它算「仓库根」会在 CI 上算出上一层目录，而症状是「manifest 不存在」——那是我们指错了，不是清单没有。
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/.." && pwd)
UNIMUTE_REPO_ROOT=${UNIMUTE_REPO_ROOT:-$(cygpath -m "$REPO" 2>/dev/null || printf '%s' "$REPO")}
export UNIMUTE_REPO_ROOT

exec "$PY" - "$@" <<'PYTHON'
import hashlib, os, sys, urllib.request

# 判决行与拒绝理由里带中文，而 Windows 上 python 的 stdout 默认按本地代码页编码——中文一进日志就成乱码，
# 读者看到的是 `?`，等于这一行没打。CI（Linux）默认 UTF-8 看不出这个问题，所以两边显式钉成 UTF-8。
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")

REPO_ROOT = os.environ.get("UNIMUTE_REPO_ROOT") or os.getcwd()
DEFAULT_MANIFEST = os.path.join(REPO_ROOT, "scripts", "corpus-1201.tsv")
HEADER = ("group", "filename", "url", "sha512", "sha256", "size_bytes")
USAGE = ("用法: fetch-mc-corpus.sh --into <目录> [--manifest <tsv>] [--refresh] | "
         "--fingerprint-only [--manifest <tsv>]")


def fail(kind, detail):
    print("MC_CORPUS_FAILED kind=%s %s" % (kind, detail))
    sys.exit(3)


def parse(argv):
    options = {"into": None, "manifest": DEFAULT_MANIFEST, "refresh": False, "fingerprint_only": False}
    position = 0
    while position < len(argv):
        token = argv[position]
        if token == "--into" and position + 1 < len(argv):
            options["into"] = argv[position + 1]; position += 2
        elif token == "--manifest" and position + 1 < len(argv):
            options["manifest"] = argv[position + 1]; position += 2
        elif token == "--refresh":
            options["refresh"] = True; position += 1
        elif token == "--fingerprint-only":
            options["fingerprint_only"] = True; position += 1
        else:
            print(USAGE)
            sys.exit(2)
    if not options["fingerprint_only"] and not options["into"]:
        print(USAGE)
        sys.exit(2)
    return options


def read_manifest(path):
    try:
        with open(path, "rb") as handle:
            raw = handle.read()
    except OSError as error:
        fail("manifest", "读不到 %s error=%s" % (path, error))
    lines = raw.decode("utf-8").splitlines()
    if not lines:
        fail("manifest", "%s 是空文件" % path)
    header = tuple(lines[0].split("\t"))
    if header != HEADER:
        fail("manifest", "%s 的表头是 %s，期望 %s" % (path, header, HEADER))
    rows = []
    # 落点由「组 + 文件名」唯一决定，所以两行同名 = 同一个路径会被写两遍。
    # 这一条必须在**解析阶段**判死：等到下载完再比对件数也行，但那时磁盘上只剩后来那份、
    # 台账里却是两行，消息只能报「件数对不上」——读者拿着总数查不出是哪两行，而修点在 manifest。
    # 同名同组不是「同一件写两次没关系」：两行的 url/sha 只要有一处不同，落盘的到底是哪一份就说不清了。
    seen = {}
    for number, line in enumerate(lines[1:], start=2):
        if not line.strip():
            continue
        columns = line.split("\t")
        if len(columns) != len(HEADER):
            fail("manifest", "%s:%d 有 %d 列，期望 %d" % (path, number, len(columns), len(HEADER)))
        row = dict(zip(HEADER, (value.strip() for value in columns)))
        key = (row["group"], row["filename"])
        if key in seen:
            fail("duplicate",
                 "group=%s filename=%s 在 manifest 里出现两次：第 %d 行与第 %d 行；"
                 "落点由「组 + 文件名」唯一决定，两行会写同一个路径，件数还会虚报一件——"
                 "件数是这条用例的分母，先改 %s 再去取件"
                 % (row["group"], row["filename"], seen[key], number, path))
        seen[key] = number
        rows.append(row)
    if not rows:
        fail("manifest", "%s 里一件语料都没有" % path)
    return raw, rows


def read_url(url):
    request = urllib.request.Request(url, headers={"User-Agent": "unimute-mc-corpus/1"})
    try:
        with urllib.request.urlopen(request, timeout=180) as response:
            return response.read()
    except Exception as error:  # 404/超时/断流都归同一档：拿不到就是没拿到，不许拿别的东西顶上
        fail("fetch", "url=%s error=%s" % (url, error))


def digest(data, name):
    return hashlib.new(name, data).hexdigest()


def target_of(into, row):
    return into.rstrip("/\\") + "/" + row["group"] + "/" + row["filename"]


def matches(path, row):
    try:
        with open(path, "rb") as handle:
            data = handle.read()
    except OSError:
        return False
    return (len(data) == int(row["size_bytes"])
            and digest(data, "sha512") == row["sha512"]
            and digest(data, "sha256") == row["sha256"])


def main():
    options = parse(sys.argv[1:])
    raw, rows = read_manifest(options["manifest"])
    fingerprint = digest(raw, "sha1")
    if options["fingerprint_only"]:
        print(fingerprint)
        return

    into = options["into"]
    for row in rows:
        if "/" not in row["filename"] and "\\" not in row["filename"]:
            continue
        fail("manifest", "filename 里带路径分隔符，落点会跑出 --into：%s" % row["filename"])

    for row in rows:
        target = target_of(into, row)
        state = "cached"
        data = None
        if options["refresh"] or not matches(target, row):
            data = read_url(row["url"])
            actual_bytes = len(data)
            if actual_bytes != int(row["size_bytes"]):
                fail("bytes", "filename=%s expected=%s actual=%d url=%s"
                     % (row["filename"], row["size_bytes"], actual_bytes, row["url"]))
            actual_sha512 = digest(data, "sha512")
            if actual_sha512 != row["sha512"]:
                fail("sha512", "filename=%s expected=%s actual=%s url=%s"
                     % (row["filename"], row["sha512"], actual_sha512, row["url"]))
            actual_sha256 = digest(data, "sha256")
            if actual_sha256 != row["sha256"]:
                fail("sha256", "filename=%s expected=%s actual=%s url=%s"
                     % (row["filename"], row["sha256"], actual_sha256, row["url"]))
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with open(target, "wb") as handle:
                handle.write(data)
            state = "downloaded"
            print("MC_CORPUS_ARTIFACT filename=%s group=%s path=%s sha512=%s actual=%s sha256=%s actual_sha256=%s bytes=%d state=%s check=ok"
                  % (row["filename"], row["group"], target, row["sha512"], actual_sha512,
                     row["sha256"], actual_sha256, actual_bytes, state))
        else:
            # 磁盘上那份已经在 matches() 里核过两条哈希与字节数；这里再从磁盘读一遍把它打出来，
            # 报告要的是「这份文件的 sha512 是什么」，不是「我认为它是」。
            with open(target, "rb") as handle:
                cached = handle.read()
            print("MC_CORPUS_ARTIFACT filename=%s group=%s path=%s sha512=%s actual=%s sha256=%s actual_sha256=%s bytes=%d state=%s check=ok"
                  % (row["filename"], row["group"], target, row["sha512"], digest(cached, "sha512"),
                     row["sha256"], digest(cached, "sha256"), len(cached), state))

    on_disk = set()
    for group in {row["group"] for row in rows}:
        for name in os.listdir(os.path.join(into, group)):
            if name.endswith(".jar"):
                on_disk.add(group + "/" + name)
    expected = {row["group"] + "/" + row["filename"] for row in rows}
    if expected != on_disk:
        missing = sorted(expected - on_disk)
        extra = sorted(on_disk - expected)
        fail("count", "manifest=%d 磁盘=%d missing=%s extra=%s into=%s"
             % (len(expected), len(on_disk), missing, extra, into))

    ledger = into.rstrip("/\\") + "/ledger.tsv"
    with open(ledger, "w", encoding="utf-8", newline="\n") as handle:
        handle.write("filename\tsha512\tsha256\tbytes\turl\tgroup\tlocal_path\n")
        for row in sorted(rows, key=lambda item: (item["group"], item["filename"])):
            handle.write("%s\t%s\t%s\t%s\t%s\t%s\t%s\n"
                         % (row["filename"], row["sha512"], row["sha256"], row["size_bytes"],
                            row["url"], row["group"], target_of(into, row)))
    with open(ledger, "rb") as handle:
        written = len(handle.read().decode("utf-8").splitlines()) - 1
    if written != len(rows):
        fail("count", "台账写了 %d 行，manifest 是 %d 行：%s" % (written, len(rows), ledger))
    print("MC_CORPUS ok count=%d ledger=%s rows=%d fingerprint=%s into=%s"
          % (len(rows), ledger, written, fingerprint, into))


main()
PYTHON
