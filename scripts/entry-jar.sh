#!/usr/bin/env bash
# 打「启动器只给一个 jar」的那种入口 jar：我们的类 + 运行时依赖全部塞进去。
#
# 为什么必须自带依赖：PCL2/官方启动器按版本 json 的 libraries 原样拼 -cp，
# 除这一条以外不会再给任何人开后门。boot 读版本清单要用 jackson，
# 少了它游戏在 UnimuteEntry 里就 NoClassDefFoundError——那时玩家看到的只是闪退。
set -euo pipefail

REPO=$(cd "$(dirname "$0")/.." && pwd)
OUT=${1:-$REPO/dist/unimute-boot-0.1.0.jar}
CLASSES=$REPO/build/classes/java/main
LIBS=${UNIMUTE_ENTRY_LIBS:-$HOME/.capy/work/mc-sandbox/tools}

[ -d "$CLASSES/dev/unimute" ] || { echo "先编译：./gradlew compileJava" >&2; exit 1; }

STAGE=$(mktemp -d)
trap 'rm -rf "$STAGE"' EXIT
cp -r "$CLASSES"/. "$STAGE"/
for jar in "$LIBS"/jackson-*.jar; do
    [ -f "$jar" ] || { echo "缺少依赖 $jar（设 UNIMUTE_ENTRY_LIBS 指向 jar 目录）" >&2; exit 1; }
    unzip -o -q "$jar" -d "$STAGE" 'com/*' 'META-INF/services/*' 2>/dev/null || true
done
rm -rf "$STAGE/META-INF"

mkdir -p "$(dirname "$OUT")"
STAGE="$(cygpath -w "$STAGE")" OUT="$(cygpath -w "$OUT")" python - <<'PY'
import os, zipfile

stage, out = os.environ["STAGE"], os.environ["OUT"]
manifest = "Manifest-Version: 1.0\r\nMain-Class: dev.unimute.boot.UnimuteEntry\r\n\r\n"
entries = sorted(os.path.relpath(os.path.join(root, name), stage).replace(os.sep, "/")
                 for root, _, names in os.walk(stage) for name in names)
with zipfile.ZipFile(out + ".tmp", "w", zipfile.ZIP_DEFLATED) as jar:
    jar.writestr("META-INF/MANIFEST.MF", manifest)
    for entry in entries:
        jar.write(os.path.join(stage, entry), entry)
os.replace(out + ".tmp", out)
print("entry jar: %s (%d 字节, %d 个条目)" % (out, os.path.getsize(out), len(entries) + 1))
PY
