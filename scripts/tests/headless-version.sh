#!/usr/bin/env bash
# 无头引导的自证（**不启动游戏、不碰 GL**：一个纯 CLI 子命令 + 读 jar 内那份 version.json）。
#
# 这一格要证的事只有一句：**我们把版本信息灌进了原版类，灌进去的就是那份 jar 自己声明的那份。**
# 判据取「读者一侧」的东西，不取我们自己的说法：
#   A1 version.json 确实从这个版本 jar 里读出来的（`jar:file:…/versions/<v>/<v>.jar!/version.json`）；
#   A2 检测**之前**那个闸门字段是 null（这一版取版本会抛 Game version not set）——
#      否则「检测完能取到版本」什么都证明不了：闸门本来就开着的版本不需要我们做这件事；
#   A3 检测之后取出的对象里带着 jar 里那份 json 声明的 id（名字原样出现）；
#   A4 json 里声明的整数（world_version / protocol_version / data_version）逐个出现在取值清单里；
#   A5 闸门的整型取值器返回的就是 json 里写的 protocol_version；
#   A6 全程没有 `Exception in thread "main"`。
# 期望值一律**当场从那份 jar 里读**，不在脚本里写死「763」这类数字：写死就等于把某一版的事实
# 钉成判据，换一版脚本自己先错。
#
# 它**不证明**什么：没有 atlas、没有 spawn、没有 tick——那是引导链运行分的事，这里一条都不碰。
#
# 两个方向都验过（这一条是判据本身的要求）：
#   放行方向——1.20.1 与 1.21.1 各 8 条全 PASS（`ran=2 passed=16 failed=0`）；
#   拒绝方向——喂一个「真 jar + 被改过的 version.json」的假版本，脚本 exit 1、7 条 FAIL，
#   而不是安静地绿（「没跑到」与「跑过了」在输出里是两件事，`ran=` 那一行就是这条的分界）。
#   注意：假版本这次停在更早的一步（那份 meta 里没有库 jar，原版类链不起来 → NoClassDefFoundError），
#   所以它证的是「输入不对就红」，不是「A3/A5 的值比较本身有牙」。值比较那一步的牙在原版侧：
#   `HeadlessVersions#requireDeclaredValues` 用同一份 json 做判据，对不上直接给
#   `HEADLESS_VERSION_DETECTION_INCOMPLETE` 并拒绝，脚本看到的就是退出码非 0。
#
# 用法：
#   bash scripts/tests/headless-version.sh                # 默认跑 meta 里有的 1.20.1 / 1.21.1
#   bash scripts/tests/headless-version.sh 1.20.1         # 只跑指定版本
# 环境变量：JAVA_HOME（默认本机那套 epsilon 运行时）、UNIMUTE_META（默认 ~/.capy/work/mc-sandbox/meta）
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
JAVA="$JAVA_HOME/bin/java"
META=${UNIMUTE_META:-$HOME/.capy/work/mc-sandbox/meta}
CLASSES="$REPO/build/classes/java/main"
ENTRY_JAR=$(ls "$REPO"/dist/unimute-boot-*.jar 2>/dev/null | head -1 || true)

[ -x "$JAVA" ] || { echo "找不到 java: $JAVA（用 JAVA_HOME 指一套 JDK）" >&2; exit 2; }
[ -d "$CLASSES" ] || { echo "找不到 $CLASSES：先跑 ./gradlew compileJava" >&2; exit 2; }
[ -d "$META/versions" ] || { echo "找不到 $META/versions：把 --meta 指的目录准备好（UNIMUTE_META 可改）" >&2; exit 2; }
# 入口 jar 带的是运行时依赖（jackson 等）。classes 放前面，保证跑的是刚编译出来的那份。
CP=$(cygpath -w "$CLASSES")
if [ -n "$ENTRY_JAR" ]; then
    CP="$CP;$(cygpath -w "$ENTRY_JAR")"
else
    echo "警告：没有 dist/unimute-boot-*.jar（跑 scripts/entry-jar.sh 生成）。缺依赖时下面会以 NoClassDefFoundError 失败。" >&2
fi

if [ "$#" -gt 0 ]; then
    VERSIONS=("$@")
else
    VERSIONS=()
    for candidate in 1.20.1 1.21.1; do
        [ -f "$META/versions/$candidate/$candidate.jar" ] && VERSIONS+=("$candidate")
    done
    if [ ${#VERSIONS[@]} -eq 0 ]; then
        echo "SKIP  没有找到任何版本 jar（$META/versions/<v>/<v>.jar）" >&2
        exit 2
    fi
fi

WORK=$(mktemp -d)
cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT
GAME="$WORK/game"
mkdir -p "$GAME"

passed=0
failed=0
ran=0
check() {
    if [ "$2" = "1" ]; then
        passed=$((passed + 1))
        echo "PASS  $1"
    else
        failed=$((failed + 1))
        echo "FAIL  $1 — $3"
    fi
}

# 从版本 jar 里那份 version.json 读出 id 与它的整数声明，一行一个，供后面的断言比对。
expected() {
    python - "$1" <<'PY'
import json, sys, zipfile
jar = sys.argv[1]
with zipfile.ZipFile(jar) as archive:
    data = json.loads(archive.read('version.json').decode('utf-8'))
print('id\t' + str(data.get('id', '')))
print('world_version\t' + str(data.get('world_version', '')))
for key in ('protocol_version', 'data_version'):
    if isinstance(data.get(key), int):
        print(key + '\t' + str(data[key]))
PY
}

for version in "${VERSIONS[@]}"; do
    jar="$META/versions/$version/$version.jar"
    if [ ! -f "$jar" ]; then
        echo "SKIP  $version：没有 $jar"
        continue
    fi
    echo "== $version"

    table=$(expected "$(cygpath -w "$jar")") || { check "$version 读 jar 内 version.json" 0 "读不出 $jar 里的 version.json"; continue; }
    declared_id=$(printf '%s\n' "$table" | awk -F'\t' '$1=="id"{print $2}')
    declared_protocol=$(printf '%s\n' "$table" | awk -F'\t' '$1=="protocol_version"{print $2}')
    declared_world=$(printf '%s\n' "$table" | awk -F'\t' '$1=="world_version"{print $2}')
    if [ -z "$declared_id" ]; then
        check "$version 读 jar 内 version.json" 0 "那份 json 里没有 id"
        continue
    fi

    out=$("$JAVA" -Dstdout.encoding=UTF-8 -cp "$CP" dev.unimute.boot.BootMain headless-version \
            --meta "$(cygpath -w "$META")" --game-dir "$(cygpath -w "$GAME")" --version "$version" 2>&1)
    rc=$?
    ran=$((ran + 1))

    check "$version 退出码 0（实际 $rc）" "$([ "$rc" -eq 0 ] && echo 1 || echo 0)" "$out"
    if printf '%s' "$out" | grep -q 'Exception in thread "main"'; then
        check "$version 没有未捕获异常" 0 "$(printf '%s' "$out" | grep -a -A3 'Exception in thread')"
    else
        check "$version 没有未捕获异常" 1 ''
    fi

    # A1：读到的 version.json 就在这个版本 jar 里
    want_jar="/versions/$version/$version.jar!/version.json"
    case "$out" in
        *"$want_jar"*) check "$version A1 version.json 来自本版本 jar" 1 '' ;;
        *) check "$version A1 version.json 来自本版本 jar" 0 "$(printf '%s' "$out" | grep -a '^HEADLESS_VERSION version.json=')" ;;
    esac

    # A2：检测之前闸门是 null
    if printf '%s' "$out" | grep -qa '^HEADLESS_VERSION gate=before-detect: null'; then
        check "$version A2 检测前闸门为 null" 1 ''
    else
        check "$version A2 检测前闸门为 null" 0 "$(printf '%s' "$out" | grep -a '^HEADLESS_VERSION gate=before-detect:')"
    fi

    fields=$(printf '%s' "$out" | grep -a '^HEADLESS_VERSION detected fields=' | head -1)
    getters=$(printf '%s' "$out" | grep -a '^HEADLESS_VERSION gateIntGetters=' | head -1)

    # A3：json 声明的 id 出现在取值清单里
    case "$fields" in
        *"String=$declared_id"*) check "$version A3 取值含 json 的 id（$declared_id）" 1 '' ;;
        *) check "$version A3 取值含 json 的 id（$declared_id）" 0 "$fields" ;;
    esac

    # A4：json 里声明的**版本对象字段**逐个出现（protocol_version 一定在；data_version 声明了才算）。
    # world_version 不在这条里：它不保证挂在可调用的取值方法上（1.20.1 有 `c()`，1.21.1 没有），
    # 原版把它当整型常量放在门类里，所以它由 A6 那条「门类按它唯一认出」来证，不按字段证。
    while IFS=$'\t' read -r key value; do
        case "$key" in
            id|world_version) continue ;;
        esac
        case "$fields" in
            *"int=$value"*) check "$version A4 取值含 $key=$value" 1 '' ;;
            *) check "$version A4 取值含 $key=$value" 0 "$fields" ;;
        esac
    done <<EOF
$table
EOF

    # A6：门类是按 world_version 那个整型常量**唯一**认出来的——这条路由退出码 0 证：
    # 找不到是 GATE_CLASS_MISSING、多个是 GATE_CLASS_AMBIGUOUS，两种都会让上面那条退出码判失败。
    if [ -n "$declared_world" ]; then
        check "$version A6 门类按 world_version=$declared_world 唯一认出（退出码 0 即证）" \
            "$([ "$rc" -eq 0 ] && echo 1 || echo 0)" "退出码 $rc"
    else
        echo "SKIP  $version A6：那份 json 没声明 world_version（本来就是拒绝的形态）"
    fi

    # A5：闸门的整型取值器给出 protocol_version（json 没声明 protocol_version 时不判，但要说明为什么跳过）
    if [ -n "$declared_protocol" ]; then
        case "$getters" in
            *"=$declared_protocol]"*|*"=$declared_protocol "*) check "$version A5 取值器返回 protocol_version=$declared_protocol" 1 '' ;;
            *) check "$version A5 取值器返回 protocol_version=$declared_protocol" 0 "$getters" ;;
        esac
    else
        echo "SKIP  $version A5：那份 json 没声明 protocol_version"
    fi
done

echo "== 汇总 ran=$ran passed=$passed failed=$failed"
[ "$failed" -eq 0 ] || exit 1
# 一条都没跑到（全是 SKIP）不是通过：那等于这一次什么都没验。
[ "$ran" -gt 0 ] || { echo "没有一个版本真的跑起来（全部 SKIP）" >&2; exit 2; }
