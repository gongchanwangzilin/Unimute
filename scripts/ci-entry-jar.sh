#!/usr/bin/env bash
# CI 上的入口 jar：gradle 以 0 退出之后，打出 dist/unimute-boot-0.1.0.jar
# （我们的类 + 运行时依赖 + 构建戳）。
#
# **它不写「构建成功」标记。** 那份标记是打包闸门的证据（scripts/build-gate.sh），
# 由**构建那一步**落下来：CI 里就是 gradle 命令之后接 printf finished=... 到 build/.unimute-build-ok。
# 让打包脚本自己写标记，等于让被检查的一方给自己发证——闸门就此失去意义。
#
# 为什么必须有这一步：CI 只跑 compileJava/compileTestJava/staticCheck，产出的
# build/classes + build/resources + build/libs 是**开发形态**，不是发行形态。从它启动的实测账：
#
#   UNIMUTE_BUILD build=unknown time=unknown tree=unknown      ← 没有包内清单，日志归因不了提交
#   HOST_LOADER_UNRESOLVED … NoClassDefFoundError: com/fasterxml/jackson/databind/ObjectMapper
#       at dev.unimute.boot.ui.SplashMods.originOf                 ← 子 JVM 的 -cp 只有 MC 库 + 我们的类
#
# 发行形态一直是入口 jar（scripts/entry-jar.sh 把运行时依赖与构建戳都塞进去），
# 缺的只是让 CI 把这一份打出来并上传。**不要**改成「让 planner 把依赖一条条塞进子 classpath」：
# 那是第二条路，两条并存的后果是发行件与 CI 件行为不一致，而差异只在玩家的机器上才显形。
set -euo pipefail

REPO=$(cd "$(dirname "$0")/.." && pwd)
cd "$REPO"

CLASSES=build/classes/java/main
[ -d "$CLASSES/dev/unimute" ] || {
    echo "[CI_ENTRY_JAR] 没有 $CLASSES/dev/unimute：先跑 ./gradlew compileJava" >&2
    exit 1
}

# 标记必须在编译那一步写（见文件头）。这里只核对它在不在，不在就拒绝——理由与整改一行给全。
if [ ! -f build/.unimute-build-ok ]; then
    echo "[CI_ENTRY_JAR] 没有 build/.unimute-build-ok：构建那一步没落「成功」标记。" >&2
    echo "[CI_ENTRY_JAR] 在 ci.yml 的编译步骤后加：mkdir -p build && printf 'finished=%s\n' \"\$(date +%s)\" > build/.unimute-build-ok" >&2
    exit 5
fi

OUT=${1:-dist/unimute-boot-0.1.0.jar}
mkdir -p "$(dirname "$OUT")"
bash scripts/entry-jar.sh "$OUT"

# 产物自证：大小与 sha256 各一行，报告里可以直接引用，不必再回 CI 翻日志。
size=$(wc -c < "$OUT" | tr -d ' ')
if command -v sha256sum >/dev/null 2>&1; then
    digest=$(sha256sum "$OUT" | cut -d' ' -f1)
else
    digest=$(shasum -a 256 "$OUT" | cut -d' ' -f1)
fi
echo "[CI_ENTRY_JAR] artifact=$OUT size=$size sha256=$digest"
