#!/usr/bin/env bash
# 打一份**可分发但不装载**的加载器：IDE 那边要「对一件制品拿到判决」，却不想先装一遍。
#
# 产出（`build/loader-dist/`，CI 里作为 artifact `loader-dist` 上传）：
#   unimute-loader.jar     可执行，主类 `dev.unimute.host.LoaderMain`
#   classpath.txt          一条命令能直接用的完整 classpath，**每行一个路径**（数据，不是脚本）
#   lib/*.jar              宿主运行时依赖（jackson / asm / tiny-remapper / mapping-io 等）
#   official-mojmap-intermediary-<sha8>.tiny   `--mappings` 用的映射表（official → mojmap → intermediary 三列）
#   mappings-sha256.txt    上面那份映射表的**内容 sha256**（不写版本号）
#   README.txt             三行：怎么取 Mojang 输入 / 怎么跑一次判决 / 判决行与退出码含义
#
# 四条约束（用户 2026-12-04 定）：
#   1. **不动 `build.gradle`**（冻结面）：这里只用 JDK 自带的 `jar` 与已有的
#      `printRuntimeClasspath` 任务，不引入 shadow 或任何插件。
#   2. `classpath.txt` 里是**路径**，不是 `$(...)`：消费方是当数据读的，不是当脚本跑。
#   3. `mappings-sha256.txt` 写**内容 sha**：同一个版本号我们能换出不同内容的表，
#      消费方分不出「我拿的是哪一份」，所以只认内容。
#   4. `README.txt` 第一行必须写「先跑 `scripts/fetch-mojang-inputs.sh`」：版本表与客户端字节
#      都已移出版本控制，不先取数会红在「找不到表」——那个红看起来像加载器坏了，其实是缺输入。
#
# 用法：bash scripts/loader-dist.sh [--out build/loader-dist]
set -uo pipefail

REPO=$(cd "$(dirname "$0")/.." && pwd)
cd "$REPO"
OUT=${1:-$REPO/build/loader-dist}
[ "$OUT" = "--out" ] && OUT=$REPO/build/loader-dist

CLASSES=$REPO/build/classes/java/main
RESOURCES=$REPO/build/resources/main
MAPS=$(ls "$REPO"/libs/maps/official-mojmap-intermediary-*.tiny 2>/dev/null | head -n1)

fail() { echo "LOADER_DIST_FAILED kind=$1 $2" >&2; exit 3; }

[ -d "$CLASSES/dev/unimute" ] || fail "no-classes" "先编译：$CLASSES 下没有 dev/unimute"
# 只认三列表（official → mojmap → intermediary）：两列表喂给重写器是「声明 official、内容 mojmap」，
# 结果是一个类都没改名而命令看起来跑成功了。挑表这一步的判据就是它自己的表头，不吃别的信号。
[ -n "$MAPS" ] || fail "no-mappings" "libs/maps 下没有 official-mojmap-intermediary-*.tiny（先跑 scripts/fetch-mojang-inputs.sh 或确认它仍被跟踪）"

rm -rf "$OUT"
mkdir -p "$OUT/lib"

# 1. 我们的类 + 资源，主类固定 LoaderMain。`jar` 是 JDK 自带工具，不引入任何插件。
JAR_ARGS=(--create --file "$OUT/unimute-loader.jar" --main-class dev.unimute.host.LoaderMain)
JAR_ARGS+=(-C "$CLASSES" .)
if [ -d "$RESOURCES" ]; then
  JAR_ARGS+=(-C "$RESOURCES" .)
fi
jar "${JAR_ARGS[@]}" || fail "jar" "jar 打包失败"

# 2. 运行时依赖：拿 gradle 已经解析好的那条 classpath，逐个拷进 lib/。
#    不猜构件集合（写死一定漏，漏了的表现是运行期 NoClassDefFoundError）。
RAW_STDOUT=$(./gradlew -q --no-daemon printRuntimeClasspath 2>/dev/null)
[ -n "${RAW_STDOUT// /}" ] || fail "classpath" "printRuntimeClasspath 没给出任何东西"
# 取**最长的一行**而不是 `tail -n1`：classpath 一旦被折行，最后一行只是尾巴，前面那些条目会静默消失，
# 而少了的一件要等到运行期 NoClassDefFoundError 才暴露（实测同一 job 内两条链给出的条目数不同：
# 一条 9、一条 10，差的正是 mixin-0.8.5）。行数一并打出来，折行就不再是猜的。
RAW_LINES=$(printf '%s
' "$RAW_STDOUT" | wc -l | tr -d ' ')
RAW_CP=$(printf '%s
' "$RAW_STDOUT" | awk '{ if (length($0) > length(best)) best = $0 } END { print best }')
# classpath 的分隔符跟着**平台**走：Windows 上是 ';'（路径里的 ':' 是盘符，不是分隔符），其它平台是 ':'。
# 原来无条件 `tr ';' ':'; tr ':' '\n'`，在 Windows 上会把 `C:\…` 劈成 `C` 与 `\…` 两条不存在的条目——
# 那台机器上这个脚本从第一天起就不可能跑通，而失败会报成「classpath 里的条目既不是文件也不是目录」。
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) CP_SEP=';' ;;
  *) CP_SEP=':' ;;
esac
RAW_ENTRIES=()
while IFS= read -r entry; do
  [ -n "$entry" ] && RAW_ENTRIES+=("$entry")
done < <(printf '%s' "$RAW_CP" | tr "$CP_SEP" '\n')

# 把「gradle 解析出了什么」原样打出来：缺一件依赖时，第一个要回答的问题是**清单里到底有没有它**，
# 只看 `deps=9` 那个数分不清「解析结果里就没有」和「有但没拷进来」。
echo "LOADER_DIST_CP raw=${#RAW_ENTRIES[@]} stdout-lines=$RAW_LINES"
for index in "${!RAW_ENTRIES[@]}"; do
  kind=file
  [ -d "${RAW_ENTRIES[$index]}" ] && kind=dir
  echo "  LOADER_DIST_CP entry=$((index + 1))/${#RAW_ENTRIES[@]} kind=$kind value=${RAW_ENTRIES[$index]}"
done

copied=0
skipped_dirs=0
COPIED_NAMES=()
for entry in ${RAW_ENTRIES[@]+"${RAW_ENTRIES[@]}"}; do
  # `printRuntimeClasspath` 的头一项是我们自己的 `build/classes/java/main`（目录）——那些类已经在
  # `unimute-loader.jar` 里了，目录不进 `lib/`。这里只许跳过**目录**：真正缺文件仍按 classpath-entry 失败。
  if [ -d "$entry" ]; then
    skipped_dirs=$((skipped_dirs + 1))
    continue
  fi
  [ -f "$entry" ] || fail "classpath-entry" "classpath 里的 $entry 既不是文件也不是目录"
  cp "$entry" "$OUT/lib/" || fail "copy" "拷 $entry 失败"
  COPIED_NAMES+=("$(basename "$entry")")
  copied=$((copied + 1))
done
[ "$copied" -gt 0 ] || fail "classpath" "从 printRuntimeClasspath 里一个依赖都没拷到"
echo "LOADER_DIST_DEPS copied=$copied skipped_dirs=$skipped_dirs names=$(printf '%s\n' ${COPIED_NAMES[@]+"${COPIED_NAMES[@]}"} | sort | paste -sd, -)"

# 3. classpath.txt：每行一个路径，第一行是 jar 自己。路径相对 dist 目录，粘到哪儿都一致。
{
  echo "unimute-loader.jar"
  for lib in "$OUT"/lib/*.jar; do
    echo "lib/$(basename "$lib")"
  done
} > "$OUT/classpath.txt"

# 4. 映射表按**内容**寻址：文件名自带 sha8，清单里再写一遍完整 sha256。
cp "$MAPS" "$OUT/" || fail "copy-mappings" "拷 $MAPS 失败"
MAP_NAME=$(basename "$MAPS")
MAP_SHA=$(sha256sum "$OUT/$MAP_NAME" | cut -d' ' -f1)
printf '%s  %s\n' "$MAP_SHA" "$MAP_NAME" > "$OUT/mappings-sha256.txt"

# 与 `scripts/mojang-inputs.tsv` 里钉的那一行对齐：两处说的不是同一份，就别发出去。
PINNED=$(awk -F'\t' -v want="libs/maps/$MAP_NAME" '$1 == want {print $2}' "$REPO/scripts/mojang-inputs.tsv")
[ -n "$PINNED" ] || fail "not-pinned" "scripts/mojang-inputs.tsv 里没有 libs/maps/$MAP_NAME 这一行"
[ "$PINNED" = "$MAP_SHA" ] || fail "pin-mismatch" "$MAP_NAME 的实际 sha256=$MAP_SHA，清单钉的是 $PINNED"

# 5. README：三行，第一行是「先取数」。
cat > "$OUT/README.txt" <<'README'
先用 `bash scripts/fetch-mojang-inputs.sh --require 1.20.1/mojmap` 取 Mojang 输入：版本表与客户端字节都已移出版本控制，不先取数会红在「找不到表」，那个红看起来像加载器坏了，其实只是缺输入。
判一件制品：`java -cp "unimute-loader.jar:lib/*" dev.unimute.host.LoaderMain --mappings <本目录的绝对路径>/official-mojmap-intermediary-<sha8>.tiny <1.20.1 的 client.jar 绝对路径> <模组 jar 绝对路径>`（默认只判不装载；`--run` 才真执行；`--dump-unmapped` 落逐条未承载声明）。**映射表与制品的路径一律给绝对路径**：经 `BootMain` 启动时子 JVM 的工作目录是 gameDir，相对路径会在那里解析，报出来是 `MAPPINGS_UNREADABLE`——那不是缺表，是路径没解析对。
判决与退出码：stdout 首行 `PASS` 或 `REFUSED`，其下逐条 `kind/code/clause/subject/detail`，末行是四桶与 `total`；退出码 0 = 计划通过、1 = 拒绝加载、2 = 参数错、3 = 加载器自身崩溃（stderr 有 `ERROR` 行）——**stdout 里没有判决行就是没跑起来，不是被拒绝**。
README

# 6. 构建戳：写进 jar 根目录的 `unimute-build.properties`，`BuildStamp` 从那里读（与
#    `scripts/entry-jar.sh` 写的是同一个资源名与同一套键）。不写的话启动日志只能报
#    `UNIMUTE_BUILD build=unknown source=absent`——那对第三方构建是诚实的降级，但**我们自己打出来的
#    产物不该落进那一档**：两个相隔若干提交的 dist 会长得一模一样，谁都无法回答「你看的是哪一版」。
#
#    取法用子 shell 里的 `cd`，不用 `git -C "$REPO"`：REPO 是 Git Bash 的 /c/… 形态，Windows 版 git
#    接 `-C /c/…` 会直接退出（实测：戳变成 unknown），那种静默失配正是构建戳要消灭的东西。
git_field() { ( cd "$REPO" && git "$@" 2>/dev/null ); }
BUILD_SHA=$(git_field rev-parse --short=8 HEAD || true)
BUILD_TIME=$(date -u +%Y-%m-%dT%H:%M:%SZ)
BUILD_TREE=$(git_field symbolic-ref --short -q HEAD || true)
[ -n "${BUILD_SHA:-}" ] || BUILD_SHA=unknown
[ -n "${BUILD_TREE:-}" ] || BUILD_TREE=detached
# 打包集合的身份：拷进来的 jar 文件名集合的指纹（同一个 sha 两次构建，库集合不同就不同）。
LIBS_ID=$(printf '%s\n' "${COPIED_NAMES[@]}" | sort | sha256sum | cut -c1-12)
[ -n "${LIBS_ID:-}" ] || fail "build-stamp" "库集合指纹算不出来（sha256sum 没输出），戳里那一行不能空着"
STAMP_STAGE=$(mktemp -d)
trap 'rm -rf "$STAMP_STAGE"' EXIT INT TERM
{
  printf 'sha=%s\n' "$BUILD_SHA"
  printf 'time=%s\n' "$BUILD_TIME"
  printf 'tree=%s\n' "$BUILD_TREE"
  printf 'libs=%s id=%s\n' "$copied" "$LIBS_ID"
} > "$STAMP_STAGE/unimute-build.properties"
jar --update --file "$OUT/unimute-loader.jar" --date=2026-01-01T00:00:00Z \
  -C "$STAMP_STAGE" unimute-build.properties || fail "build-stamp" "把构建戳写进 unimute-loader.jar 失败"
# 回读核对：写进去的东西要从**读者那一侧**看得见，不信「jar --update 成功了」这句自述。
STAMP_BACK=$(unzip -p "$OUT/unimute-loader.jar" unimute-build.properties 2>/dev/null | tr '\n' ' ')
case "$STAMP_BACK" in
  *"sha=$BUILD_SHA"*) : ;;
  *) fail "build-stamp-readback" "jar 里读回来的戳不是刚写的那份: ${STAMP_BACK:-<空>}" ;;
esac
echo "LOADER_DIST_BUILD sha=$BUILD_SHA time=$BUILD_TIME tree=$BUILD_TREE libs=$copied libs.id=$LIBS_ID"

echo "LOADER_DIST ok out=$OUT jar=$(sha256sum "$OUT/unimute-loader.jar" | cut -d' ' -f1) deps=$copied skipped_dirs=$skipped_dirs mappings=$MAP_NAME mappings.sha256=$MAP_SHA classpath.entries=$((copied + 1))"
