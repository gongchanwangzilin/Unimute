#!/usr/bin/env bash
# 产出 API 目录面板 / 节点库的机器可读输入：`build/api-index.tsv`。
#
# 为什么由 CI 生成、而不是让 IDE 那边解析 javadoc：javadoc 写的是意图，class 文件写的是**运行期真有的成员**。
# 两者会分叉（源码里的条件编译、包私有成员看着像公开、`@Deprecated` 的还在但没人调），
# 所以这份表只从 `build/classes/java/main` 读——`javap -p -s`，不解析源码一个字节。
#
# 列序写死（IDE 那边按位读，改一列就是改契约）：
#
#   binary_name <TAB> descriptor <TAB> package_prefix <TAB> visibility <TAB> upstream_semver <TAB> class_file
#
#   binary_name      `net/fabricmc/api/ModInitializer#onInitialize`；字段写 `#FIELD:名字`；
#                    构造写成 `<init>`；类这一级也有一行（`#` 部分留空），否则节点库画不出树。
#   descriptor       JVM 描述符（`()V`）；类级行写 `-`。
#   package_prefix   四个垫片前缀之一（net.fabricmc / net.minecraftforge / org.spongepowered /
#                    org.apache.logging），否则 `dev.unimute`。
#   visibility       只有三个值：`shim` / `internal` / `public`。
#                    **`public` 这一版必须是 0**：我们现在没有主动对外的 API；产出非 0 就按判据写错退出 3。
#   upstream_semver  **javadoc 不在 class 文件里**，所以这一版一律 `-`。要真填只有两条路：编译期嵌标记
#                    （动 `build.gradle`/源码）或解析源码（本条被明令禁止）。两条都不许，
#                    所以 `-` 是这一版唯一诚实的值——不是「没取到就当空」。
#   class_file       `build/classes/java/main/...` 的相对路径（出错时能直接跳）。
#
# 只发 public 成员：非 public 成员在包外本来就叫不到，列进来只会让 IDE 报一堆假「可调用」。
# 但它们**不许静默消失**：末行的 `skipped_non_public=N` 就是它们。
#
# 用法：bash scripts/api-index.sh [--classes build/classes/java/main] [--out build/api-index.tsv]
set -uo pipefail

PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python（用 PYTHON 指一个）" >&2; exit 2; }
command -v javap >/dev/null 2>&1 || { echo "找不到 javap（JDK 不在 PATH 上）" >&2; exit 2; }

UNIMUTE_REPO_ROOT=$(cd "$(dirname "$0")/.." && pwd)
command -v cygpath >/dev/null 2>&1 && UNIMUTE_REPO_ROOT=$(cygpath -w "$UNIMUTE_REPO_ROOT")
export UNIMUTE_REPO_ROOT

exec "$PY" - "$@" <<'PYTHON'
import os
import subprocess
import sys

ROOT = os.environ.get("UNIMUTE_REPO_ROOT") or os.getcwd()
USAGE = "用法: api-index.sh [--classes build/classes/java/main] [--out build/api-index.tsv]"
SHIM_PREFIXES = ("net.fabricmc", "net.minecraftforge", "org.spongepowered", "org.apache.logging")
# 上游还有第五个前缀（`cpw/mods/**`：Forge 的 modlauncher / jarhandling）。它不在上面那张表里，
# 硬塞进 `dev.unimute` 会让 IDE 把一个垫片当成我们自己的内部类；往契约列里加第五个值又不是我能定的。
# 所以先**数出来、报出来**，等口径。
UNLISTED_PREFIXES = ("cpw.mods",)
HEADER = ["binary_name", "descriptor", "package_prefix", "visibility", "upstream_semver", "class_file"]

rows = []
counters = {"classes": 0, "members": 0, "skipped_non_public": 0, "unlisted": 0}


def fail(kind, detail):
    print("API_INDEX_FAILED kind=%s %s" % (kind, detail), flush=True)
    sys.exit(3)


def parse(argv):
    options = {"classes": os.path.join(ROOT, "build", "classes", "java", "main"),
               "out": os.path.join(ROOT, "build", "api-index.tsv")}
    position = 0
    while position < len(argv):
        token = argv[position]
        if token in ("--classes", "--out") and position + 1 < len(argv):
            options[token[len("--"):]] = argv[position + 1]
            position += 2
        elif token in ("-h", "--help"):
            print(USAGE)
            sys.exit(0)
        else:
            print("不认识的参数 %s\n%s" % (token, USAGE))
            sys.exit(2)
    options["classes"] = os.path.abspath(options["classes"])
    options["out"] = os.path.abspath(options["out"])
    return options


def class_names(classes_root):
    names = []
    for folder, _dirs, files in os.walk(classes_root):
        for name in files:
            if not name.endswith(".class") or name in ("module-info.class", "package-info.class"):
                continue
            relative = os.path.relpath(os.path.join(folder, name), classes_root)
            names.append(relative[:-len(".class")].replace(os.sep, "/"))
    return sorted(names)


def javap_outputs(classes_root, names):
    """分块跑 `javap -p -s`：一块太大命令行会炸，一块太小 JVM 启动次数翻倍。"""
    chunk = 50
    for start in range(0, len(names), chunk):
        batch = names[start:start + chunk]
        command = ["javap", "-p", "-s", "-cp", classes_root] + [name.replace("/", ".") for name in batch]
        finished = subprocess.run(command, capture_output=True, text=True)
        if finished.returncode != 0:
            fail("javap", "exit=%d batch=%d error=%s"
                 % (finished.returncode, start // chunk, finished.stderr.strip()[:400]))
        yield batch, finished.stdout


def package_prefix(internal_name):
    dotted = internal_name.replace("/", ".")
    for prefix in SHIM_PREFIXES:
        if dotted == prefix or dotted.startswith(prefix + "."):
            return prefix
    for prefix in UNLISTED_PREFIXES:
        if dotted == prefix or dotted.startswith(prefix + "."):
            return "__unlisted__:" + prefix
    return "dev.unimute"


def member_name(line, simple_name):
    """成员行取名字：方法取 `(` 之前最后一段，字段取 `;` 之前最后一段；构造折成 `<init>`。"""
    text = line.strip().rstrip(";")
    if "(" in text:
        head = text.split("(", 1)[0].strip()
        tokens = head.split()
        if not tokens:
            return ""
        name = tokens[-1]
        return "<init>" if name.rsplit(".", 1)[-1] == simple_name else name
    tokens = text.split()
    return tokens[-1] if tokens else ""


def emit(binary_name, descriptor, current, class_file):
    prefix = package_prefix(current)
    visibility = "shim" if prefix != "dev.unimute" else "internal"
    rows.append([binary_name, descriptor, prefix, visibility, "-", class_file])


def walk(text, expected):
    index = 0
    current = None
    simple = ""
    pending = None  # (成员行原文, 是不是 public)
    for line in text.splitlines():
        stripped = line.strip()
        if line and not line[0].isspace() and stripped.endswith("{"):
            # 类名**不许**从 javap 的表头里取：带类型参数的类，表头是
            # `public class com.foo.Bar<T extends com.foo.Baz> {`，取最后一个 token 会得到 `Baz>`。
            # javap 按参数顺序输出类块，所以按顺序对回我们传进去的名字，再核一次简单名。
            if index >= len(expected):
                fail("javap-order", "类块比传进去的多：expected=%d" % len(expected))
            current = expected[index]
            simple = current.rsplit("/", 1)[-1]
            if simple not in stripped:
                fail("javap-order", "第 %d 个类块对不上：expected=%s header=%s"
                     % (index, simple, stripped[:80]))
            index += 1
            emit(current, "-", current, "build/classes/java/main/%s.class" % current)
            counters["classes"] += 1
            if package_prefix(current).startswith("__unlisted__:"):
                counters["unlisted"] += 1
            pending = None
            continue
        if current is None:
            continue
        if stripped.startswith("descriptor:"):
            if pending is not None:
                line_text, is_public = pending
                name = member_name(line_text, simple)
                if name and is_public:
                    separator = "#FIELD:" if "(" not in line_text else "#"
                    emit(current + separator + name, stripped.split(":", 1)[1].strip(), current,
                         "build/classes/java/main/%s.class" % current)
                    counters["members"] += 1
                elif not is_public:
                    counters["skipped_non_public"] += 1
            pending = None
            continue
        if stripped.endswith(";") and "static {}" not in stripped:
            pending = (stripped, stripped.startswith("public"))
            continue
        if stripped == "}":
            current = None
            pending = None
    if index != len(expected):
        fail("javap-order", "类块比传进去的少：expected=%d got=%d 首个缺的=%s"
             % (len(expected), index, expected[index]))


def main():
    options = parse(sys.argv[1:])
    if not os.path.isdir(options["classes"]):
        fail("no-classes", "classes=%s 不存在（先编译，或把 --classes 指对）" % options["classes"])
    names = class_names(options["classes"])
    if not names:
        fail("no-classes", "classes=%s 下一份 .class 都没有" % options["classes"])
    for batch, text in javap_outputs(options["classes"], names):
        walk(text, batch)
    out_dir = os.path.dirname(options["out"])
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)
    rows.sort(key=lambda row: (row[0], row[1]))
    with open(options["out"], "w", encoding="utf-8", newline="\n") as handle:
        handle.write("\t".join(HEADER) + "\n")
        for row in rows:
            handle.write("\t".join(row) + "\n")
    shims = sum(1 for row in rows if row[3] == "shim")
    internals = sum(1 for row in rows if row[3] == "internal")
    publics = sum(1 for row in rows if row[3] == "public")
    print("API_INDEX ok classes=%d rows=%d shim=%d internal=%d public=%d skipped_non_public=%d unlisted_prefix=%d out=%s"
          % (counters["classes"], len(rows), shims, internals, publics, counters["skipped_non_public"],
             counters["unlisted"], os.path.relpath(options["out"], ROOT)), flush=True)
    if counters["unlisted"]:
        print("API_INDEX_UNCLASSIFIED prefix=cpw.mods classes=%d —— 上游第五个前缀，口径没定，先报数"
              % counters["unlisted"], flush=True)
    if publics != 0:
        fail("public-not-zero", "count=%d —— 判据把不该算 public 的算成 public 了" % publics)
    if internals == 0 and shims == 0:
        fail("empty", "rows=%d —— 一行都没产出，判据没生效" % len(rows))


if __name__ == "__main__":
    main()
PYTHON
