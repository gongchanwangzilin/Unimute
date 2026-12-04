#!/usr/bin/env bash
# 用「继承式启动器」的合并语义把 PCL2 别名 json 真启动一次。
#
# 这不是模拟：PCL2 拿到 1.20.1-unimute.json 后做的正是这几步——读 inheritsFrom 的父版本、
# 父在前子在后拼 libraries 与 arguments、按 rules 过滤、解 natives、代入占位符、拼 -cp。
# 这里少做的只有 GUI 上的那一下点击；能拉起来说明别名 json 本身是完整的，
# 拉不起来就是 json 的缺陷（缺库、变量没代入、mainClass 错），而不是"启动器玄学"。
set -uo pipefail

SANDBOX=${SANDBOX:-$HOME/.capy/work/mc-sandbox}
VERSION=${VERSION:-$SANDBOX/pcl2/versions/1.20.1-unimute/1.20.1-unimute.json}
PARENT=${PARENT:-$SANDBOX/meta/versions/1.20.1/1.20.1.json}
GAMEDIR=${GAMEDIR:-$SANDBOX/run-pcl2}
LOG=${LOG:-$SANDBOX/out/pcl2-launch.log}
TIMEOUT=${TIMEOUT:-90}
HERE=$(cd "$(dirname "$0")" && pwd)
. "$HERE/lib/platform.sh"
# 默认 JDK 只在**本机开发**时有意义；CI 与别人的机器上由 JAVA 环境变量给。
# 可执行名的差异（bin/java 与 bin/java.exe）由 unimute_java 处理，这里不写死哪一个。
if [ -z "${JAVA:-}" ]; then
    JAVA=$(unimute_java) || { echo "找不到 java：设 JAVA 或 JAVA_HOME" >&2; exit 2; }
fi

mkdir -p "$(dirname "$LOG")" "$GAMEDIR"

# python 是原生进程：Git Bash 的 /c/...、/d/... 它不认，所以先换成这个平台的形态。
# 判据在 scripts/lib/platform.sh，其它平台上是恒等——此前这里无条件调 cygpath，
# 而 Linux 上根本没有 cygpath，于是五个路径全成了空串交给 python（PR #27）。
VERSION="$(unimute_native_path "$VERSION")" PARENT="$(unimute_native_path "$PARENT")" \
SANDBOX="$(unimute_native_path "$SANDBOX")" GAMEDIR="$(unimute_native_path "$GAMEDIR")" \
LOG="$(unimute_native_path "$LOG")" TIMEOUT="$TIMEOUT" JAVA="$(unimute_native_path "$JAVA")" \
python - <<'PYEOF'
import json, os, subprocess, sys, zipfile, time

version = os.environ["VERSION"]
parent_path = os.environ["PARENT"]
sandbox = os.environ["SANDBOX"]
gamedir = os.environ["GAMEDIR"]
log_path = os.environ["LOG"]
timeout = int(os.environ["TIMEOUT"])
java = os.environ["JAVA"]

alias = json.load(open(version, encoding="utf-8"))
parent = json.load(open(parent_path, encoding="utf-8"))
# 官方库在 meta/libraries，我们自己的别名库在 pcl2/libraries——两条都要找
libraries_roots = [os.path.join(sandbox, "meta", "libraries"),
                   os.path.join(sandbox, "pcl2", "libraries")]
natives_dir = os.path.join(sandbox, "natives-pcl2")


def rules_allow(rules):
    if not rules:
        return True
    allowed = False
    for rule in rules:
        os_rule = rule.get("os") or {}
        if os_rule.get("name") not in (None, "windows"):
            continue
        if os_rule.get("arch") == "x86":
            continue
        if any(value is not False for value in (rule.get("features") or {}).values()):
            continue
        allowed = rule.get("action") == "allow"
    return allowed


def flatten(entries):
    out = []
    for entry in entries or []:
        if isinstance(entry, dict):
            if rules_allow(entry.get("rules")):
                value = entry.get("value")
                out.extend(value if isinstance(value, list) else [value])
        else:
            out.append(entry)
    return out


def maven_path(name, classifier=None):
    parts = name.split(":")
    group, artifact, ver = parts[0], parts[1], parts[2]
    classifier = classifier or (parts[3] if len(parts) > 3 else None)
    suffix = "-" + classifier if classifier else ""
    return "/".join([group.replace(".", "/"), artifact, ver,
                     "%s-%s%s.jar" % (artifact, ver, suffix)])


def locate(relative):
    for root in libraries_roots:
        candidate = os.path.join(root, relative)
        if os.path.isfile(candidate):
            return candidate
    return None


def library_path(library):
    downloads = library.get("downloads") or {}
    artifact = downloads.get("artifact")
    relative = artifact["path"] if artifact and artifact.get("path") else maven_path(library["name"])
    return locate(relative)


merged = parent.get("libraries", []) + alias.get("libraries", [])
# 启动器还会把父版本自己的 jar（原版 client）放在 classpath 最前面——它不在 libraries 里
parent_jar = os.path.join(sandbox, "meta", "versions", parent.get("id", "1.20.1"),
                          parent.get("id", "1.20.1") + ".jar")
classpath = [parent_jar] if os.path.isfile(parent_jar) else []
missing_parent_jar = [] if classpath else [parent.get("id", "1.20.1") + ".jar"]
missing = []
os.makedirs(natives_dir, exist_ok=True)
for library in merged:
    if not rules_allow(library.get("rules")):
        continue
    natives = library.get("natives") or {}
    if natives:
        classifier = (natives.get("windows") or "").replace("${arch}", "64")
        if not classifier:
            continue
        artifact = (library.get("downloads") or {}).get("classifiers", {}).get(classifier)
        path = os.path.join(libraries_root, artifact["path"]) if artifact and artifact.get("path") \
            else os.path.join(libraries_root, maven_path(library["name"], classifier))
        if os.path.isfile(path):
            with zipfile.ZipFile(path) as archive:
                for member in archive.namelist():
                    if member.lower().endswith(".dll") and "/" not in member.strip("/"):
                        archive.extract(member, natives_dir)
        continue
    path = library_path(library)
    if path:
        classpath.append(path)
    else:
        missing.append(library["name"])

placeholders = {
    "auth_player_name": "UnimuteDev",
    "version_name": alias.get("id", "1.20.1-unimute"),
    "game_directory": gamedir,
    "assets_root": os.path.join(sandbox, "meta", "assets"),
    "assets_index_name": (alias.get("assetIndex") or parent.get("assetIndex") or {}).get("id", "5"),
    "natives_directory": natives_dir,
    "launcher_name": "unimute-boot",
    "launcher_version": "0.1.0",
    "classpath": os.pathsep.join(classpath),
    "classpath_separator": os.pathsep,
    "library_directory": libraries_roots[0],
    "version_type": alias.get("type", "release"),
    "user_type": "legacy",
    "auth_uuid": "0" * 32,
    "auth_access_token": "0",
    "clientid": "",
    "auth_xuid": "",
    "user_properties": "{}",
    "resolution_width": "854",
    "resolution_height": "480",
}


def substitute(tokens):
    out = []
    for token in tokens:
        for key, value in placeholders.items():
            token = token.replace("${%s}" % key, value)
        out.append(token)
    return out


jvm_args = substitute(flatten(parent.get("arguments", {}).get("jvm"))
                      + flatten(alias.get("arguments", {}).get("jvm")))
game_args = substitute(flatten(parent.get("arguments", {}).get("game"))
                       + flatten(alias.get("arguments", {}).get("game")))
main_class = alias.get("mainClass") or parent.get("mainClass")

leftover = [t for t in jvm_args + game_args if "${" in str(t)]
extra = os.environ.get("EXTRA_GAME_ARGS", "").split()
if extra:
    game_args = game_args + extra

argv = [java] + jvm_args + [main_class] + game_args
if os.environ.get("DRYRUN"):
    # 只打印最终命令行、不启动：验收要「完整命令行」时用它，不必再起一次游戏。
    print(" ".join(argv))
    raise SystemExit(0)

with open(log_path, "w", encoding="utf-8") as log:
    log.write("# 由 scripts/pcl2-launch.sh 解析 %s + %s\n" % (os.path.basename(version), os.path.basename(parent_path)))
    log.write("# mainClass=%s libraries=%d 缺失=%s\n" % (main_class, len(classpath), missing or "无"))
    if leftover:
        log.write("# 未代入的占位符: %s\n" % leftover)
    log.flush()

print("mainClass  : %s" % main_class)
print("classpath  : %d 个库" % len(classpath))
print("缺失库     : %s" % ((missing + missing_parent_jar) or "无"))
print("未代入占位符: %s" % (leftover or "无"))
print("启动中（%ds 上限），日志 %s" % (timeout, log_path))
sys.stdout.flush()

started = time.time()
with open(log_path, "a", encoding="utf-8") as log:
    proc = subprocess.Popen(argv, stdout=log, stderr=subprocess.STDOUT, cwd=gamedir)
    try:
        code = proc.wait(timeout=timeout)
        verdict = "exited"
    except subprocess.TimeoutExpired:
        subprocess.run(["taskkill", "/F", "/T", "/PID", str(proc.pid)],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        code = 4
        verdict = "still_running"
print("exit: %s (%d) %.0fs" % (verdict, code, time.time() - started))
PYEOF
