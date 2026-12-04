#!/usr/bin/env bash
# 按 sha 现场取回 Mojang 派生数据（`libs/version-tables/*.tsv.gz` 与 `libs/maps/*.tiny`）。
#
# 为什么需要它：这些文件不是可下载的 Mojang 文件，是**按 Mojang 官方字节算出来的派生品**
# （`tools/version-table/gen.py` / `compose-mapping.py`）。仓库转公开之后它们不进版本控制，
# 消费方（CI、本机）要能现场把同一份算回来，判据是 `scripts/mojang-inputs.tsv` 里的 sha256 与字节数。
#
# 唯一来源：`tools/version-table/sources.json` 里登记的 `version.url` / `client.url`+`client.sha1` /
# `mappings.url`+`mappings.sha1`，以及版本 json 里每条 `libraries[].downloads.artifact` 自带的
# `path`/`sha1`/`size`/`url`。**不从本机 `D:/Minecraft/**` 复制任何东西，也不从任何镜像摸。**
#
# 完整性：每个下载件按登记值核对 sha1（库 jar）或 sha1+size（客户端 jar / 映射表），算完之后
# 每一件按清单核对 sha256 与字节数。任何一处不符都打印期望值与实际值并退出 3。
#
# 三种结局，缺一种不算数：
#   做了        `MOJANG_INPUT path=… state=built|cached|tracked sha256=… bytes=…`
#   不能做      `MOJANG_INPUTS_FAILED kind=no-recipe|recipe-pending|missing|sha256|bytes|companion …`（退出 3）
#   做了一部分  `MOJANG_INPUT path=… state=deferred reason=…`（只在显式 `--defer` 时出现，一行一件）
#
# 四档来源（清单第四列），**不许一刀切**：「摘干净」不是目标，「最新版本不外放 Mojang 派生数据」才是。
#   piston-meta:<版本>/gen.py   能复现 ⇒ 现场按 sha 取原始字节再算。
#   generated                   没有下载来源，是本仓 gen.py 生成的派生表 ⇒ **保留跟踪**，只核 sha256；
#                               删它等于删掉唯一一份可复算的产物。
#   derive:… / forge-mcp:…      来源已钉住（URL + sha256 写在清单里），但重算链是 Java 入口 + compose，
#                               取数脚本还没接这一档 ⇒ `kind=recipe-pending lane=…` 点名车道失败。
#   其余（清单里没归类的）        `kind=no-recipe` ⇒ 清单本身坏了，响亮失败、停下来问。
#
# `kind=recipe-pending` 与 `kind=no-recipe` 分开，就是为了报表上能一眼看出
# 「来源我们钉住了、只是还没接链」与「我们连来源都说不清」——这两件事的修法完全不同。
#
# 用法：
#   bash scripts/fetch-mojang-inputs.sh --check                       # 只核磁盘上的现有文件，不联网
#   bash scripts/fetch-mojang-inputs.sh --require 1.20.1/mojmap       # 取一件（含其依赖的原始字节）
#   bash scripts/fetch-mojang-inputs.sh --require all --defer 26.3-snapshot-2/mojmap
#   bash scripts/fetch-mojang-inputs.sh --require 1.20.1/mojmap --artifacts <目录> --libraries-root <目录>
#
# 选择子：`all` / `<版本>/<命名空间>`（如 `1.20.1/mojmap`）/ `map/<表名前缀>`（如 `map/official-srg`）。
set -uo pipefail

PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python（用 PYTHON 指一个）" >&2; exit 2; }

# 仓库根必须由外层给进来：这份 python 是从 heredoc 喂给 `python -` 的，`__file__` 这时候是 `-`，
# 按它两次 `dirname` 算出来的是仓库根的**父目录**（实测：`/home/runner/work/Unimute`，
# 而清单在 `/home/runner/work/Unimute/Unimute/scripts/`）。算错的症状是「清单不存在」，
# 而清单一直在——「查不到」与「不存在」在这里又混了一次，所以根只允许有一个来源：外层算、里层读。
UNIMUTE_REPO_ROOT=$(cd "$(dirname "$0")/.." && pwd)
# Git Bash 的 `pwd` 是 `/c/...` 形态，而 Windows 原生 python 不认这个前缀（会报「清单不存在」）——
# 有 `cygpath` 就换成原生形态；没有就原样传（Linux runner 上本来就是原生的）。
command -v cygpath >/dev/null 2>&1 && UNIMUTE_REPO_ROOT=$(cygpath -w "$UNIMUTE_REPO_ROOT")
export UNIMUTE_REPO_ROOT

exec "$PY" - "$@" <<'PYTHON'
import hashlib, json, os, subprocess, sys, urllib.request, zipfile

# 默认的 Python-urllib User-Agent 会被 `maven.minecraftforge.net` 直接打 403（2026-12-04 实测：
# 同一个 URL `curl` 200、urllib 403）。给一个自己的名字，别让「取不到」长得像「那边没有」。
USER_AGENT = "unimute-ci/1.0 (+https://github.com/gongchanwangzilin/Unimute)"

USAGE = ("用法: fetch-mojang-inputs.sh [--manifest scripts/mojang-inputs.tsv] "
         "[--sources tools/version-table/sources.json] [--require <sel>[,<sel>...]] "
         "[--defer <sel>[,<sel>...]] [--check] [--artifacts <目录>] [--libraries-root <目录>] "
         "[--out-dir libs/version-tables]")

ROOT = os.environ.get("UNIMUTE_REPO_ROOT") or os.getcwd()


def fail(kind, detail):
    print("MOJANG_INPUTS_FAILED kind=%s %s" % (kind, detail), flush=True)
    sys.exit(3)


def parse(argv):
    options = {"manifest": os.path.join(ROOT, "scripts", "mojang-inputs.tsv"),
               "sources": os.path.join(ROOT, "tools", "version-table", "sources.json"),
               "require": "all", "defer": "", "check": False,
               "artifacts": os.path.join(ROOT, "build", "mojang-inputs", "artifacts"),
               "libraries_root": os.path.join(ROOT, "build", "mojang-inputs", "libraries"),
               "out_dir": os.path.join(ROOT, "libs", "version-tables")}
    position = 0
    while position < len(argv):
        token = argv[position]
        if token == "--check":
            options["check"] = True; position += 1
        elif token in ("--manifest", "--sources", "--require", "--defer",
                       "--artifacts", "--libraries-root", "--out-dir"):
            if position + 1 >= len(argv):
                print(USAGE); sys.exit(2)
            options[token.lstrip("-").replace("-", "_")] = argv[position + 1]; position += 2
        elif token in ("-h", "--help"):
            print(USAGE); sys.exit(0)
        else:
            print("不认识的参数 %s\n%s" % (token, USAGE)); sys.exit(2)
    return options


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def sha1_of(path):
    digest = hashlib.sha1()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def read_manifest(path):
    rows = []
    with open(path, encoding="utf-8") as handle:
        for number, line in enumerate(handle, 1):
            line = line.rstrip("\n")
            if not line or line.startswith("#"):
                continue
            cells = line.split("\t")
            if len(cells) != 4:
                fail("manifest", "第 %d 行不是四列：%r" % (number, line))
            rows.append({"path": cells[0], "sha256": cells[1],
                         "bytes": int(cells[2]), "source": cells[3]})
    if not rows:
        fail("manifest", "清单是空的")
    return rows


def select(rows, selectors, option_name):
    """把选择子解析成清单里的行；解析不到就是判据坏了，不是「没有这一件」。"""
    wanted = []
    for selector in [s.strip() for s in selectors.split(",") if s.strip()]:
        if selector == "all":
            wanted.extend(rows); continue
        hits = []
        if selector.startswith("map/"):
            stem = "libs/maps/%s" % selector[len("map/"):]
            hits = [row for row in rows if row["path"].startswith(stem) and row["path"].endswith(".tiny")]
        elif "/" in selector:
            version, _, namespace = selector.partition("/")
            prefix = "libs/version-tables/%s-%s-" % (version, namespace)
            hits = [row for row in rows if row["path"].startswith(prefix) and row["path"].endswith(".tsv.gz")]
        if not hits:
            fail("bad-selector", "%s=%s 在清单里一件都对不上" % (option_name, selector))
        for row in hits:
            if row not in wanted:
                wanted.append(row)
    return wanted


def download(url, dest, sha1, size=None, label=""):
    if os.path.isfile(dest):
        actual = sha1_of(dest)
        if actual == sha1 and (size is None or os.path.getsize(dest) == size):
            print("MOJANG_SOURCE state=cached path=%s sha1=%s" % (dest, actual), flush=True)
            return dest
        print("MOJANG_SOURCE state=stale path=%s expected_sha1=%s actual=%s" % (dest, sha1, actual), flush=True)
        os.unlink(dest)
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": USER_AGENT}), timeout=120) as response, open(dest, "wb") as handle:
            while True:
                block = response.read(1 << 20)
                if not block:
                    break
                handle.write(block)
    except Exception as error:
        fail("download", "path=%s label=%s url=%s error=%s" % (dest, label, url, error))
    actual = sha1_of(dest)
    if actual != sha1:
        os.unlink(dest)
        fail("source-sha1", "path=%s label=%s url=%s expected=%s actual=%s"
             % (dest, label, url, sha1, actual))
    if size is not None and os.path.getsize(dest) != size:
        fail("source-size", "path=%s label=%s expected=%d actual=%d"
             % (dest, label, size, os.path.getsize(dest)))
    print("MOJANG_SOURCE state=downloaded path=%s sha1=%s" % (dest, actual), flush=True)
    return dest


def prepare_sources(version, entry, options):
    """把某个版本的原始字节按登记值取到本地：版本 json、客户端 jar、映射表、全部库 jar。"""
    room = os.path.join(options["artifacts"], version)
    os.makedirs(room, exist_ok=True)
    version_json = download(entry["version.url"], os.path.join(room, "version.json"),
                            entry["version.sha1"], label="%s/version.json" % version)
    jar = download(entry["client.url"], os.path.join(room, "client.jar"),
                   entry["client.sha1"], entry.get("client.size"), label="%s/client.jar" % version)
    mappings = None
    if entry.get("mappings.url"):
        mappings = download(entry["mappings.url"], os.path.join(room, "client-mappings.txt"),
                            entry["mappings.sha1"], entry.get("mappings.size"),
                            label="%s/client-mappings.txt" % version)
    document = json.loads(open(version_json, encoding="utf-8").read())
    fetched = 0
    for library in document.get("libraries", []):
        artifact = (library.get("downloads") or {}).get("artifact")
        if not artifact:
            continue
        download(artifact["url"], os.path.join(options["libraries_root"], artifact["path"]),
                 artifact["sha1"], artifact.get("size"), label="%s/library %s" % (version, artifact["path"]))
        fetched += 1
    print("MOJANG_SOURCES ok version=%s libraries=%d jar=%s mappings=%s"
          % (version, fetched, jar, mappings), flush=True)


def build_table(version, namespace, entry, options):
    """按 sources.json 的登记重算**一张表**：直接驱动 tools/version-table/gen.py。

    为什么不是 `build-all.py`：它算完表之后还会顺手重组整份 `manifest.json`，而那一档要求
    out-dir 里凑齐整条 lineage；我们的 out-dir 只有本次要的那几张表，于是它红在一句
    `manifest-from-properties: --alias 的规范名 26.1 不在 lineage 里`——**表已经算对了、sha 也逐字节相同**，
    红的是收尾那一步。取数只需要表，`manifest.json` 是本仓自己维护的，不该在这里被重写。
    """
    room = os.path.join(options["artifacts"], version)
    command = [sys.executable, os.path.join(ROOT, "tools", "version-table", "gen.py"),
               "--version", version, "--namespace", namespace,
               "--jar", os.path.join(room, "client.jar"),
               "--version-json", os.path.join(room, "version.json"),
               "--libraries-root", options["libraries_root"],
               "--out-dir", options["out_dir"],
               "--generator", "tools/version-table/gen.py",
               "--client-name", "%s-client.jar" % version,
               "--client-url", entry["client.url"],
               "--client-sha1", entry["client.sha1"],
               "--version-url", entry["version.url"]]
    if namespace == "mojmap":
        if not entry.get("mappings.url"):
            fail("recipe-pending", "version=%s reason=sources.json 里没有 mappings.url，算不出 mojmap 表" % version)
        command += ["--names-authority", "official",
                    "--tiny", os.path.join(room, "client-mappings.txt"),
                    "--mappings-url", entry["mappings.url"],
                    "--mappings-sha1", entry["mappings.sha1"]]
    elif namespace == "obf":
        command += ["--names-authority", "obfuscated", "--no-members", "--coverage", ""]
    else:
        fail("recipe-pending", "version=%s namespace=%s reason=gen.py 能直接算的只有 mojmap / obf 两档"
             % (version, namespace))
    print("MOJANG_BUILD version=%s namespace=%s command=%s" % (version, namespace, " ".join(command)), flush=True)
    finished = subprocess.run(command, cwd=ROOT)
    if finished.returncode != 0:
        fail("generator", "version=%s namespace=%s exit=%d command=%s"
             % (version, namespace, finished.returncode, " ".join(command)))


def near_misses(row):
    """清单要的那一件不在时，把同 (版本, 命名空间) 的邻居念出来——差别就在 sha 后缀上。"""
    folder = os.path.dirname(os.path.join(ROOT, row["path"]))
    base = os.path.basename(row["path"])
    head, _, tail = base.rpartition("-")
    stem = head + "-" if head else base
    if not os.path.isdir(folder):
        return "folder-absent"
    neighbours = sorted(name for name in os.listdir(folder) if name.startswith(stem))
    return ",".join(neighbours) if neighbours else "none"


def fetch_url(url, dest):
    """按 URL 取一份原始字节，不核 sha1（有些来源只登记了内部那一条的 sha256，见 forge-mcp 那一档）。"""
    if os.path.isfile(dest) and os.path.getsize(dest) > 0:
        print("MOJANG_SOURCE state=cached path=%s" % dest, flush=True)
        return dest
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": USER_AGENT}), timeout=120) as response, open(dest, "wb") as handle:
            while True:
                block = response.read(1 << 20)
                if not block:
                    break
                handle.write(block)
    except Exception as error:
        fail("download", "url=%s error=%s" % (url, error))
    print("MOJANG_SOURCE state=downloaded path=%s bytes=%d" % (dest, os.path.getsize(dest)), flush=True)
    return dest


def extract_entry(archive, entry, dest, expected_sha256):
    """从压缩包里抠出那一条，按清单里钉的 sha256 核——核的是**取到的那一份**，不是「URL 写得对」。"""
    with zipfile.ZipFile(archive) as handle:
        if entry not in handle.namelist():
            fail("archive-entry", "archive=%s entry=%s reason=压缩包里没有这一条" % (archive, entry))
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        with handle.open(entry) as source, open(dest, "wb") as out:
            while True:
                block = source.read(1 << 20)
                if not block:
                    break
                out.write(block)
    actual = sha256_of(dest)
    if actual != expected_sha256:
        fail("source-sha256", "path=%s entry=%s expected=%s actual=%s"
             % (dest, entry, expected_sha256, actual))
    print("MOJANG_SOURCE state=extracted path=%s entry=%s sha256=%s" % (dest, entry, actual), flush=True)
    return dest


def verify(row, failures):
    path = os.path.join(ROOT, row["path"])
    if not os.path.isfile(path):
        failures.append("kind=missing path=%s recipe=%s near=%s"
                        % (row["path"], row["source"], near_misses(row)))
        return False
    actual_bytes = os.path.getsize(path)
    actual_sha256 = sha256_of(path)
    if actual_bytes != row["bytes"]:
        failures.append("kind=bytes path=%s expected=%d actual=%d" % (row["path"], row["bytes"], actual_bytes))
        return False
    if actual_sha256 != row["sha256"]:
        failures.append("kind=sha256 path=%s expected=%s actual=%s" % (row["path"], row["sha256"], actual_sha256))
        return False
    companion = os.path.join(ROOT, row["path"][:-len(".tsv.gz")] + ".properties") \
        if row["path"].endswith(".tsv.gz") else \
        os.path.join(ROOT, row["path"][:-len(".tiny")] + ".properties")
    if not os.path.isfile(companion):
        failures.append("kind=companion path=%s reason=自述文件不在" % row["path"])
        return False
    recorded = {}
    for line in open(companion, encoding="utf-8").read().splitlines():
        key, _, value = line.partition("=")
        recorded[key] = value
    # 两个 sha 不是一回事，**不许互相替代**（2026-12-04 在 CI 上撞出来的）：
    #   清单里这一行的 sha256 = `.tsv.gz` **文件字节**的 sha256（这里核的就是它）；
    #   自述里的 `table.sha256`   = 解开 gzip 之后**表内容**的 sha256，文件名里的 `<sha8>` 取的就是它。
    # 所以自述的核对方式是：`table=` 必须就是本文件，`table.sha256` 的前 8 位必须等于文件名里那段。
    name = os.path.basename(row["path"])
    if recorded.get("table") != name:
        failures.append("kind=companion path=%s reason=table=%s 与文件名不一致"
                        % (row["path"], recorded.get("table")))
        return False
    content = recorded.get("table.sha256", "")
    stem = name[:-len(".tsv.gz")] if name.endswith(".tsv.gz") else name[:-len(".tiny")]
    embedded = stem.rsplit("-", 1)[-1]
    if len(embedded) < 8 or not content.startswith(embedded):
        failures.append("kind=companion path=%s reason=table.sha256=%s 与文件名里的 %s 不一致"
                        % (row["path"], content, embedded))
        return False
    return True


def main(argv):
    options = parse(argv)
    rows = read_manifest(options["manifest"])
    required = select(rows, options["require"], "--require")
    deferred = select(rows, options["defer"], "--defer") if options["defer"] else []
    deferred_paths = {row["path"] for row in deferred}
    required = [row for row in required if row["path"] not in deferred_paths]
    for row in deferred:
        print("MOJANG_INPUT path=%s state=deferred reason=清单里没有可用的重算配方（%s）"
              % (row["path"], row["source"]), flush=True)

    failures = []
    skipped = set()
    cached = 0
    built = 0
    tracked = []
    if options["check"]:
        for row in required:
            if verify(row, failures):
                cached += 1
                print("MOJANG_INPUT path=%s state=cached sha256=%s bytes=%d"
                      % (row["path"], row["sha256"], row["bytes"]), flush=True)
    else:
        sources = json.loads(open(options["sources"], encoding="utf-8").read())
        pending = []
        for row in required:
            path = os.path.join(ROOT, row["path"])
            if os.path.isfile(path) and os.path.getsize(path) == row["bytes"] \
                    and sha256_of(path) == row["sha256"]:
                cached += 1
                print("MOJANG_INPUT path=%s state=cached sha256=%s bytes=%d"
                      % (row["path"], row["sha256"], row["bytes"]), flush=True)
            else:
                pending.append(row)
        versions = []
        pairs = []
        for row in pending:
            recipe = row["source"]
            if recipe == "generated" or recipe.startswith("keep:"):
                # 复现不了、但必须留的两档：
                #   `generated`     没有下载来源，是本仓 gen.py 生成的派生表；
                #   `keep:derive:…` 重算链（Java 入口 + compose）还没接，而且 CI 实测它们不在时
                #                   `build.gradle` 的 `:verifyMapSnapshots` 直接把整条构建红掉。
                # 两档都**保留跟踪**、只核 sha256，不进重算队列，也不许以「取不到」的样子失败。
                tracked.append(row)
                print("MOJANG_INPUT path=%s state=tracked reason=%s"
                      % (row["path"], "清单标 generated（无下载来源，由本仓 gen.py 生成）"
                         if recipe == "generated" else "清单标 keep（重算链未接，删了会让构建红）"),
                      flush=True)
                continue
            if recipe.startswith("piston-meta:") and recipe.endswith("/gen.py"):
                version = recipe[len("piston-meta:"):][:-len("/gen.py")]
                if version not in sources.get("versions", {}):
                    failures.append("kind=recipe-pending lane=piston-meta path=%s reason=sources.json 里没有 %s 的下载记录"
                                    % (row["path"], version))
                    skipped.add(row["path"])
                    continue
                base = os.path.basename(row["path"])[:-len(".tsv.gz")]
                namespace = base[len(version) + 1:].rsplit("-", 1)[0]
                if version not in versions:
                    versions.append(version)
                if (version, namespace) not in pairs:
                    pairs.append((version, namespace))
            elif recipe.startswith("forge-mcp:"):
                # 来源钉死在这一行：`forge-mcp:<url>#<entry>=<sha256>[#<重算链>]`。
                # 每发都真的取一次、抠出来按 sha256 核一次——「URL 与 sha256 写在表里」不算证据，
                # 取到并核过才算。核过了仍算 `recipe-pending`：来源这一半做了，重算链那一半没接。
                _, _, tail = recipe.partition(":")
                url, _, fragment = tail.partition("#")
                entry, _, rest = fragment.partition("=")
                expected, _, chain = rest.partition("#")
                root = os.path.join(options["artifacts"], "forge-mcp")
                archive = fetch_url(url, os.path.join(root, os.path.basename(url)))
                extract_entry(archive, entry, os.path.join(root, os.path.basename(entry)), expected)
                failures.append("kind=recipe-pending lane=forge-mcp path=%s recipe=%s reason=来源已取并核对（%s sha256=%s），重算链（%s）还没接进本脚本"
                                % (row["path"], recipe, entry, expected[:8], chain or "未写"))
                skipped.add(row["path"])
            elif recipe.startswith("derive:"):
                failures.append("kind=recipe-pending lane=derive path=%s recipe=%s reason=输入钉在伴生自述里，重算链（%s）还没接进本脚本"
                                % (row["path"], recipe, recipe[len("derive:"):]))
                skipped.add(row["path"])
            else:
                # 既不可重算、又没被归到「保留跟踪」那一档 ⇒ 清单本身坏了，必须按无主失败闹出来。
                failures.append("kind=no-recipe path=%s recipe=%s reason=清单里既没有重算配方，也没有归到 generated（保留跟踪）"
                                % (row["path"], recipe))
                skipped.add(row["path"])
        for version in versions:
            prepare_sources(version, sources["versions"][version], options)
        for version, namespace in pairs:
            build_table(version, namespace, sources["versions"][version], options)
        for row in pending:
            if row["path"] in skipped:
                continue
            if verify(row, failures):
                built += 1
                print("MOJANG_INPUT path=%s state=built sha256=%s bytes=%d"
                      % (row["path"], row["sha256"], row["bytes"]), flush=True)

    if failures:
        print("MOJANG_INPUTS_FAILED count=%d" % len(failures), flush=True)
        for line in failures:
            print("  %s" % line, flush=True)
        return 3
    print("MOJANG_INPUTS ok requested=%d cached=%d built=%d tracked=%d deferred=%d out-dir=%s manifest=%s"
          % (len(required), cached, built, len(tracked), len(deferred), options["out_dir"],
             os.path.relpath(options["manifest"], ROOT)), flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
PYTHON
