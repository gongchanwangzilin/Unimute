#!/usr/bin/env bash
# scripts/lib/platform.sh 的正反两面：平台判据只有一处，所以这一处的两个分支都要有用例。
#
# 为什么需要它：`"$JAVA_HOME/bin/java.exe"`、写死的 `;`、无条件的 `cygpath -w` 这三样在六个脚本里各写过一遍，
# 在 Windows 上全对、在 Linux 上分别是「找不到文件」「整条 classpath 变成一个不存在的路径」「command not found」。
# 这类错不崩、不报码，只是脚本在另一半玩家那里根本跑不起来——所以判据收成一处之后，两个平台都要各判一次。
#
# Linux 那一侧用 PATH 上的 `uname` 垫片模拟：判据读的是 `uname -s`，那就把 uname 换掉，
# 而不是把判据改成可注入参数（判据本身不该为了测试变形）。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
LIB="$REPO/scripts/lib/platform.sh"
FAILED=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

# —— 1) 原平台：分隔符必须与本机内核一致，不能是写死的那一个。
actual=$(unimute_cp_sep 2>/dev/null || true)
# 函数在子 shell 里才干净；直接 source 再调。
actual=$(bash -c '. "$1"; unimute_cp_sep' _ "$LIB")
case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*) want=';' ;;
    *) want=':' ;;
esac
if [ "$actual" = "$want" ]; then
    pass "本机（$(uname -s)）分隔符 = '$want'"
else
    fail "本机分隔符错了：期望 '$want'，得到 '$actual'"
fi

# —— 2) 模拟 Linux：uname 说 Linux 时必须是 ':'，而路径必须是恒等（不是 C:\ 形态）。
mkdir -p "$WORK/shim"
cat >"$WORK/shim/uname" <<'EOS'
#!/usr/bin/env bash
echo Linux
EOS
chmod +x "$WORK/shim/uname"
lin_sep=$(PATH="$WORK/shim:$PATH" bash -c '. "$1"; unimute_cp_sep' _ "$LIB")
lin_path=$(PATH="$WORK/shim:$PATH" bash -c '. "$1"; unimute_native_path /tmp/abc' _ "$LIB")
if [ "$lin_sep" = ':' ]; then pass "Linux 模拟分隔符 = ':'"; else fail "Linux 模拟分隔符错了：'$lin_sep'"; fi
if [ "$lin_path" = '/tmp/abc' ]; then pass "Linux 模拟路径恒等：$lin_path"; else fail "Linux 模拟路径被改写：$lin_path"; fi
lin_cp=$(PATH="$WORK/shim:$PATH" bash -c '. "$1"; shift; unimute_cp "$@"' _ "$LIB" /a /b "")
if [ "$lin_cp" = '/a:/b' ]; then pass "Linux 模拟 classpath 拼接与空条目跳过：$lin_cp"; else fail "Linux 模拟 classpath 错了：'$lin_cp'"; fi

# —— 3) 模拟 Windows：uname 说 MSYS 时必须是 ';'（这条在真机上也是同一分支，但用垫片跑才证明判据读的是 uname）。
cat >"$WORK/shim/uname" <<'EOS'
#!/usr/bin/env bash
echo MINGW64_NT-10.0
EOS
chmod +x "$WORK/shim/uname"
win_sep=$(PATH="$WORK/shim:$PATH" bash -c '. "$1"; unimute_cp_sep' _ "$LIB")
if [ "$win_sep" = ';' ]; then pass "Windows 模拟分隔符 = ';'"; else fail "Windows 模拟分隔符错了：'$win_sep'"; fi

# —— 4) java 解析：无 `.exe` 的 JDK 目录必须能找到（Linux 形态），有 `.exe` 的（Windows 形态）也要能找到。
mkdir -p "$WORK/jdk-linux/bin" "$WORK/jdk-windows/bin"
printf '#!/usr/bin/env bash\necho linux-java\n' >"$WORK/jdk-linux/bin/java"
printf '#!/usr/bin/env bash\necho windows-java\n' >"$WORK/jdk-windows/bin/java.exe"
chmod +x "$WORK/jdk-linux/bin/java" "$WORK/jdk-windows/bin/java.exe"
got_linux=$(JAVA_HOME="$WORK/jdk-linux" bash -c '. "$1"; unimute_java' _ "$LIB")
got_windows=$(JAVA_HOME="$WORK/jdk-windows" bash -c '. "$1"; unimute_java' _ "$LIB")
if [ "$got_linux" = "$WORK/jdk-linux/bin/java" ]; then pass "JAVA_HOME 无 .exe 时解析到 bin/java"; else fail "解析错了：'$got_linux'"; fi
if [ "$got_windows" = "$WORK/jdk-windows/bin/java.exe" ]; then pass "JAVA_HOME 只有 .exe 时解析到 bin/java.exe"; else fail "解析错了：'$got_windows'"; fi

# —— 5) JAVA_HOME 是空壳、PATH 上也没有 java 时，必须**明确报错**，不许打一条空路径交给 shell
# （空路径在 exec 里是「执行不了」的静默版：调用方拿到空串，随后的错误指向别处）。
mkdir -p "$WORK/empty-jdk/bin"
mkdir -p "$WORK/nopath"
out=$("$BASH" -c 'export PATH="$1"; . "$2"; unimute_java' _ "$WORK/nopath" "$LIB" 2>&1) && rc=0 || rc=$?
if [ "$rc" -ne 0 ] && [ -n "$out" ]; then
    pass "找不到 java 时明确报错（rc=$rc）：$out"
else
    fail "找不到 java 时没报错（rc=$rc，输出 '$out'）"
fi

# —— 6) 窗口抓取在非 Windows 上要**显式停**并说清替代路径，不许表现成 `powershell: command not found`
# （那会让「这个平台没实现这个能力」被读成「脚本坏了」）。
cat >"$WORK/shim/uname" <<'EOS'
#!/usr/bin/env bash
echo Linux
EOS
chmod +x "$WORK/shim/uname"
cap_out=$(PATH="$WORK/shim:$PATH" bash "$REPO/scripts/capture-window.sh" "$WORK/shot.png" 2>&1) && cap_rc=0 || cap_rc=$?
if [ "$cap_rc" -eq 2 ] && printf '%s' "$cap_out" | grep -q 'CAPTURE_UNSUPPORTED'; then
    pass "非 Windows 上窗口抓取显式停（rc=2）：$(printf '%s' "$cap_out" | head -1)"
else
    fail "非 Windows 上窗口抓取没有显式停（rc=$cap_rc，输出 '$(printf '%s' "$cap_out" | head -1)'）"
fi

if [ "$FAILED" -gt 0 ]; then
    echo "PLATFORM_HELPER FAILED=$FAILED"
    exit 1
fi
echo "PLATFORM_HELPER OK"
