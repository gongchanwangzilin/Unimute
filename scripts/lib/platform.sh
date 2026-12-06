#!/usr/bin/env bash
# 平台差异的**唯一**落点：java 可执行名、classpath 分隔符、Windows 形态路径。
#
# 为什么要有这个文件：同一件事在六个脚本里各写一遍，六份都会漂。
# 实测形态——`"$JAVA_HOME/bin/java.exe"` 写死在 alias-audit.sh 与 button-verify.sh 里、
# classpath 分隔符写死 `;`、`cygpath -w` 无条件调用：三样在 Windows 上都对，在 Linux 上
# 分别是「找不到文件」「整条 classpath 变成一条不存在的路径」「command not found」。
# 这不是功能缺失，是我们自己发的脚本在另一半玩家那里根本跑不起来。
#
# 规矩：平台判据只在这里出现；别的脚本一律调这里的函数，不自己判 `uname`、不自己拼 `.exe`。
#
# 用法：
#   . "$HERE/lib/platform.sh"
#   JAVA=$(unimute_java) || exit 2  # 绝对路径优先，最后回落到 PATH 上的 java
#   CP=$(unimute_cp "a/b" "c.jar")  # 按平台拼 classpath
#   P=$(unimute_native_path "a/b")  # Windows 上换成 java.exe 认的形态；其它平台恒等
set -uo pipefail

# 平台词：windows / linux / macos。只在这里算一次。
# 用 uname 而不是 $OS：MSYS 与 Cygwin 上 $OS 都是 Windows_NT，但两者都按 POSIX 跑 bash，
# 而 java.exe 只认 Windows 形态的路径——所以判据是「这套 bash 跑在哪个内核上」。
unimute_platform() {
    case "$(uname -s 2>/dev/null || echo unknown)" in
        MINGW*|MSYS*|CYGWIN*) echo windows ;;
        Darwin) echo macos ;;
        *) echo linux ;;
    esac
}

# java 可执行文件：`$JAVA_HOME/bin/java` 与 `$JAVA_HOME/bin/java.exe` 两个名字都认，
# 都不在就回落到 PATH 上的 `java`。
unimute_java() {
    # 判名字不能靠 `[ -f "$JAVA_HOME/bin/java" ]`：MSYS 的可执行名魔法会把 `java` 解析到 `java.exe`
    # （`-f` 与 `-x` 都吃这一套），于是「这个 JDK 只有 .exe」被抹平，两个平台的差别在判据里直接消失。
    # 改成读目录里**真实的**文件名。
    if [ -n "${JAVA_HOME:-}" ] && [ -d "$JAVA_HOME/bin" ]; then
        local f base
        for f in "$JAVA_HOME/bin"/*; do
            base=$(basename "$f")
            case "$base" in
                java|java.exe)
                    if [ -x "$f" ]; then
                        printf '%s\n' "$f"
                        return 0
                    fi
                    ;;
            esac
        done
    fi
    command -v java 2>/dev/null || {
        echo "找不到 java：JAVA_HOME=${JAVA_HOME:-（未设置）} 下没有 bin/java 或 bin/java.exe，PATH 上也没有" >&2
        return 1
    }
}

# classpath 分隔符：Windows 的 JVM 只认 ';'，其余平台只认 ':'。
unimute_cp_sep() {
    if [ "$(unimute_platform)" = "windows" ]; then echo ';'; else echo ':'; fi
}

# 若干路径 → 一条 classpath，按平台的分隔符拼。空参数跳过（空条目在 JVM 里表示「当前目录」，
# 那会让加载器的类路径随 cwd 漂）。
unimute_cp() {
    local sep out="" entry
    sep=$(unimute_cp_sep)
    for entry in "$@"; do
        [ -n "$entry" ] || continue
        if [ -z "$out" ]; then out="$entry"; else out="$out$sep$entry"; fi
    done
    printf '%s\n' "$out"
}

# 交给 java.exe 的正规形态：Windows 上用 cygpath 换，其它平台恒等。
# cygpath 不在时也恒等——那是「我们已经在这个平台的形态里了」，不是缺依赖。
unimute_native_path() {
    local p=$1
    if [ "$(unimute_platform)" = "windows" ] && command -v cygpath >/dev/null 2>&1; then
        cygpath -w "$p"
    else
        printf '%s\n' "$p"
    fi
}
