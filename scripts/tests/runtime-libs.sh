#!/usr/bin/env bash
# `scripts/runtime-libs.sh` 的判据：打包集合来自 Gradle 的 runtimeClasspath 全量，
# 坐标从缓存路径读出来，认不出的条目不猜、未解析到依赖不打包。
#
# 为什么必须有用例：这里曾经是一份写死的白名单（jackson×3 + asm 一族），于是 `tiny-remapper` 与
# `mapping-io` 从来没进过入口 jar；后来又差点因为「自己加了个同名 Gradle 任务」让整条链在第一步就断。
# 这两种形态都不报错、只表现为「发行件缺类」，所以判据要钉在脚本自己身上。
#
# 用法：bash scripts/tests/runtime-libs.sh      （不需要 Gradle，不需要网络）
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
LIBS="$HERE/../runtime-libs.sh"
CACHE=${GRADLE_CACHE:-$HOME/.gradle/caches/modules-2/files-2.1}
FAILED=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

jar_of() {
    find "$CACHE/$1" -name "$2" 2>/dev/null | grep -v sources | head -1
}

TR=$(jar_of net.fabricmc/tiny-remapper 'tiny-remapper-*.jar')
MI=$(jar_of net.fabricmc/mapping-io 'mapping-io-*.jar')
ASMC=$(jar_of org.ow2.asm/asm 'asm-9*.jar')

if [ -z "$TR" ] || [ -z "$MI" ] || [ -z "$ASMC" ]; then
    echo "SKIP  本机缓存里没有 tiny-remapper / mapping-io / asm（不影响脚本本身）"
    exit 0
fi

run() {
    UNIMUTE_RUNTIME_CLASSPATH=$1 bash "$LIBS" . 2>&1
}

# 1) 正常形态：自己的产物目录被丢掉，三个坐标按缓存布局读出来。
CP="build\\classes\\java\\main;build\\resources\\main;$(cygpath -w "$TR");$(cygpath -w "$MI");$(cygpath -w "$ASMC");"
OUT=$(run "$CP")
STATUS=$?
if [ "$STATUS" -ne 0 ]; then
    fail "full-classpath：本该成功，退出 $STATUS —— $(printf '%s' "$OUT" | head -3 | tr '\n' ' ')"
else
    problems=""
    for expect in "net.fabricmc:tiny-remapper:" "net.fabricmc:mapping-io:" "org.ow2.asm:asm:"; do
        printf '%s\n' "$OUT" | cut -f1 | grep -q "^${expect}" || problems="$problems 缺 ${expect%:}"
    done
    if printf '%s\n' "$OUT" | grep -q 'classes'; then
        problems="$problems 自己的 build 目录没被丢掉"
    fi
    if [ -n "$problems" ]; then
        fail "full-classpath：坐标不对 ——$problems"
    else
        pass "full-classpath：三个坐标都按缓存布局读出来，自己的产物目录已丢掉"
    fi
fi

# 2) 认不出的条目：必须失败并点名，不许猜一个坐标写进 bundled=。
#    这里用一份**真实存在但不在缓存布局里**的 jar：否则会先撞上「jar 不存在」，测不到坐标解析这一条。
OUTSIDE=$(mktemp -d)/outside-cache-lib.jar
cp "$TR" "$OUTSIDE"
OUT=$(run "$(cygpath -w "$TR");$(cygpath -w "$OUTSIDE");")
if [ "$?" -ne 0 ] && printf '%s' "$OUT" | grep -q '无法从缓存路径读出坐标'; then
    pass "unknown-path：认不出的条目被拒绝并点名"
else
    fail "unknown-path：认不出的条目没有让脚本失败 —— $(printf '%s' "$OUT" | head -3 | tr '\n' ' ')"
fi

# 3) 缺硬要求：只有 asm、没有 tiny-remapper / mapping-io，必须失败并点名缺的那件。
OUT=$(run "$(cygpath -w "$ASMC");")
if [ "$?" -ne 0 ] && printf '%s' "$OUT" | grep -q 'tiny-remapper'; then
    pass "missing-tinyremapper：只有 asm 时点名缺 tiny-remapper"
else
    fail "missing-tinyremapper：缺发行件硬依赖却通过了 —— $(printf '%s' "$OUT" | head -3 | tr '\n' ' ')"
fi

# 4) Forge 随包库：night-config 的坐标必须出现在打包集合里（版本抄自 Forge 47.4.28 清单）。
OUT=$(run "$(cygpath -w "$ASMC");$(cygpath -w "$TR");$(cygpath -w "$MI");")
if printf '%s\n' "$OUT" | cut -f1 | grep -q '^com.electronwill.night-config:core:'; then
    pass "forge-bundled-nightconfig：night-config:core 与 :toml 都进了打包集合"
else
    fail "forge-bundled-nightconfig：night-config 不在打包集合里 —— $(printf '%s' "$OUT" | head -3 | tr '\n' ' ')"
fi
if printf '%s\n' "$OUT" | cut -f1 | grep -q '^com.electronwill.night-config:toml:3.6.4$'; then
    pass "forge-bundled-version：版本是从 Forge 47.4.28 清单抄的 3.6.4"
else
    fail "forge-bundled-version：night-config:toml 的版本不是 3.6.4"
fi

# 5) Forge 清单不在：不许猜一个版本（猜出来的版本号正是「不许自己挑」那条要禁的）。
OUT=$(UNIMUTE_META=/nonexistent-meta run "$(cygpath -w "$ASMC");$(cygpath -w "$TR");$(cygpath -w "$MI");")
if [ "$?" -ne 0 ] && printf '%s' "$OUT" | grep -q 'Forge 版本清单'; then
    pass "forge-json-absent：清单不在时失败并点名，不猜版本"
else
    fail "forge-json-absent：清单不在却没有失败 —— $(printf '%s' "$OUT" | head -3 | tr '\n' ' ')"
fi

# 6) 一条都没有：不许据此打一个空壳。
OUT=$(run "")
if [ "$?" -ne 0 ]; then
    pass "empty-classpath：解析出 0 条时失败"
else
    fail "empty-classpath：空 classpath 被当成「没有依赖」通过了"
fi

if [ "$FAILED" -gt 0 ]; then
    echo "RUNTIME_LIBS FAIL  $FAILED 条用例失败"
    exit 1
fi
echo "RUNTIME_LIBS PASS  7 条用例全部符合预期"
